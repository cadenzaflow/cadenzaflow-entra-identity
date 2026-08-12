# Microsoft Entra ID — Complete Setup and Testing Guide

A self-contained, click-by-click guide for using **cadenzaflow-entra-identity** with a
CadenzaFlow application (e.g. [opentmf-cadenzaflow](https://github.com/opentmf/opentmf-cadenzaflow)):
from creating an Entra ID tenant with nothing in hand, through every portal artifact,
to verified browser SSO and REST API calls. Every step and every error in the
Troubleshooting section was observed during a real bring-up.

Placeholders used throughout:

| Placeholder | Meaning | Example shape |
|---|---|---|
| `{TENANT_ID}` | Directory (tenant) ID — a GUID | `bd0cf673-…-2f728e2fc377` |
| `{TENANT_DOMAIN}` | Primary domain | `contoso.onmicrosoft.com` |
| `{CLIENT_ID}` | Application (client) ID of the app registration — a GUID | `e4dc919b-…` |
| `{CLIENT_SECRET}` | The client secret **Value** (~40 chars, NOT a GUID) | `q8X~…` |
| `{BASE_URL}` | The application's external base URL incl. context path | `http://localhost:8091/cadenzaflow/v1` |

---

## 0. Concepts in one minute

- **Tenant** — your own instance of the Entra directory (users, groups, apps). Cloud
  only: there is **no local/Docker Entra ID**; tests in this repo simulate Graph with
  WireMock, and this guide covers the live verification.
- **App registration** — the identity of *your application* inside the tenant. It
  owns: the **client ID** (public identifier), **client secrets** (credentials for
  the app itself), **API permissions** (what the app may ask Graph for),
  **redirect URIs** (where browser logins may return to), **App Roles** (role names
  stamped into tokens for users you assign), and an **Application ID URI**
  (`api://{CLIENT_ID}` — the audience of tokens issued *for your API*).
- **Admin consent** — a tenant admin's one-time approval of the permissions the app
  requests. In your own tenant, you are that admin.
- **Application vs Delegated permissions** — *Application* permissions act as the
  app itself (used by this plugin's client-credentials Graph calls); *Delegated*
  permissions act on behalf of a signed-in user (used by browser SSO for the
  `openid/profile/email` claims).
- **This plugin** implements the engine's read-only identity SPI against Microsoft
  Graph: user id = `mail` attribute (UPN fallback), group id = group `displayName`
  (must be unique; GUID mode available), transitive memberships, security groups
  only, SSO-only (no password login — Entra ROPC is a legacy grant).

---

## 1. Create the tenant (skip if you have one)

1. Go to https://entra.microsoft.com and sign in with any Microsoft account
   (a personal one works; Entra ID **Free** tier is sufficient for everything here).
   If asked to create a directory: *Overview → Manage tenants → Create* →
   tenant type "Microsoft Entra ID" → pick an org name and initial domain
   (`something.onmicrosoft.com`).
2. Note from *Identity → Overview*: the **Tenant ID** (`{TENANT_ID}`) and the
   **Primary domain** (`{TENANT_DOMAIN}`).
3. You are the **Global Administrator** of this tenant — all consents below are
   self-service. The general Azure signup may ask a credit card for verification;
   Entra/Graph usage in this guide costs nothing.
4. Heads-up: your admin user object is an *external identity* (UPN like
   `you_hotmail.com#EXT#@{TENANT_DOMAIN}`) and usually has **no `mail` attribute**.
   With the §4 browser-SSO settings it **cannot sign in to the webapps** — the login
   fails with `Attribute value for 'email' cannot be null` (see the box in §2.1).
   Always use the clean member user created next.

## 2. Directory test data

### 2.1 Test user

*Identity → Users → All users → New user → Create new user*:

1. **User principal name**: e.g. `cadenza-test` @ `{TENANT_DOMAIN}`.
2. **Display name** and an initial **password** (auto or your own — either way it is
   **temporary**, see the lifecycle box).
3. Create, then open the user → **Properties → Edit properties** → *Contact
   information* → **Email** → set the address that should become the engine user id
   (no mailbox needed; this populates the Graph `mail` attribute). **Save.**

> **Why the Email field is not optional, and why the UPN fallback does not cover it.**
> Two different components read a mail address, at two different moments:
>
> 1. **Browser sign-in** — Spring Security's `user-name-attribute: email` (§4) reads the
>    `email` claim out of the **Graph `/oidc/userinfo`** response. Graph returns that
>    claim only for accounts that have a mailbox or a `mail` attribute; for the rest the
>    field is simply absent and the login fails with
>    `Attribute value for 'email' cannot be null`.
> 2. **Directory lookup** — the plugin then resolves the user and their groups, and it is
>    *here* that `fallback-to-upn-when-mail-empty` applies.
>
> The fallback belongs to step 2, so it cannot rescue step 1: the request never gets that
> far. A mail-less account therefore cannot use the webapps, no matter how the plugin is
> configured. Setting **Email** on the test user fixes it for good; alternatively point
> `user-name-attribute` at a claim every account has (`preferred_username`), at the cost
> of engine user ids that are UPNs rather than mail addresses.

> **Password lifecycle.** Every admin-created or admin-reset password carries a
> "force change at next sign-in" flag. It becomes permanent only after **one
> interactive browser login** where the user chooses their own password. Until then,
> any non-interactive use (curl/ROPC) fails with `AADSTS50055 user_password_expired`.
> The portal cannot mint a permanent password directly (Graph could, via
> `passwordProfile.forceChangePasswordNextSignIn=false`, but that needs the
> `User.ReadWrite.All` application permission this setup deliberately omits).

Optionally create a second user *not* in the admin group (negative tests).

### 2.2 Administrator group

*Identity → Groups → All groups → New group* (if "Groups" is not visible, use the
portal's top search bar → "Groups"):

- **Group type**: `Security` (not Microsoft 365 — the plugin ignores non-security
  groups by default).
- **Group name**: exactly the value you will configure as
  `administrator-group-name`, e.g. `camunda-admin`. Group display names used as
  engine group ids must be **unique in the tenant**.
- **Membership type**: `Assigned`; add the test user under *Members*.

The plugin resolves this group via Graph **at engine startup** and fails fast if it
is missing or ambiguous. Members receive full engine/webapp admin authorizations.

## 3. App registration

*Identity → Applications → App registrations → New registration*:

- Name: e.g. `cadenzaflow-identity`; supported account types: *Accounts in this
  organizational directory only*; no redirect URI yet → **Register**.
- From *Overview*, note the **Application (client) ID** = `{CLIENT_ID}`.

### 3.1 Client secret — beware Value vs Secret ID

*Certificates & secrets → Client secrets → New client secret* → description +
expiry → **Add** → copy the **Value** column **immediately** (it is masked forever
after you leave the page).

> ⚠️ The table shows two columns. **Secret ID** is a 36-character GUID and is *not*
> the secret — using it yields `AADSTS7000215: Invalid client secret`. The real
> **Value** is ~40 characters including `~`/`.` etc. Lost it? Just add a new secret
> and delete the old row.

Store it outside git/chat — e.g. on the test machine:
`setx ENTRA_CLIENT_SECRET "<Value>"` (only *newly started* shells see it).

### 3.2 Application permissions for Graph (the identity plugin)

*API permissions → Add a permission → Microsoft Graph → **Application permissions***:

- `User.Read.All`
- `GroupMember.Read.All`

→ *Add permissions* → click **Grant admin consent for {tenant}** (button above the
list) → the Status column must show green check marks. These are **read-only**; the
plugin never writes to the directory.

### 3.3 Delegated permissions (browser SSO claims)

Same page → *Add a permission → Microsoft Graph → **Delegated permissions*** →
`openid`, `profile`, `email` → *Add permissions* → **Grant admin consent** again.

### 3.4 Redirect URI (browser SSO)

*Authentication → Add a platform → Web* → Redirect URI:

```
{BASE_URL}/login/oauth2/code/azure
```

e.g. `http://localhost:8091/cadenzaflow/v1/login/oauth2/code/azure`. Must match the
running application exactly (scheme, host, port, path) or logins fail with
`AADSTS50011`.

### 3.5 Optional email claim in ID tokens

*Token configuration → Add optional claim* → tick `email` → *Add* (accept the "turn on
the Microsoft Graph email permission" prompt if shown). Do this **twice — once for
token type `ID` and once for `Access`**: optional claims are declared per token type,
and the two layers consume different tokens (browser SSO reads the ID token, the REST
API validates the access token). Without the Access-token entry the API principal
falls back to `sub`, an opaque pairwise GUID in the audit trail.

*Token configuration* is only available on the **App registration** — the Enterprise
application blade (where role assignments are made) has no such menu item. If it is
not visible, confirm you opened the app under *App registrations → All applications*;
the equivalent edit is the `optionalClaims` block in the **Manifest**.

### 3.6 Expose an API + App Roles (REST API tokens)

Tokens for *your API* (not Graph tokens!) need an audience and roles:

1. *Expose an API* → **Set** the Application ID URI (accept `api://{CLIENT_ID}`) →
   *Add a scope*: scope name `access`, "Admins only", any display text → *Add scope*.

   > **Token version (affects `iss` and `aud`).** By default the registration mints
   > **v1** access tokens: `iss: https://sts.windows.net/{TENANT_ID}/` (trailing
   > slash) and `aud: api://{CLIENT_ID}`. Switching it to **v2** yields
   > `iss: https://login.microsoftonline.com/{TENANT_ID}/v2.0` and `aud:` the **bare
   > client id**. v2 is recommended — it matches what the ID tokens already use.
   > Either way, decode a real token at https://jwt.ms and configure the resource
   > server with the exact values: a strict issuer/audience check rejects mismatches
   > with 401. The requested `scope` keeps the `api://{CLIENT_ID}/access` form in
   > both versions.

   **Switching the access-token version to 2:**

   a. Open the **App registration** (not the Enterprise application — that blade has
      no Manifest item): *Identity → Applications → App registrations →* **All
      applications** *→ your app*. Direct link:
      `https://entra.microsoft.com/#view/Microsoft_AAD_RegisteredApps/ApplicationMenuBlade/~/Overview/appId/{CLIENT_ID}`
   b. Left menu → expand **Manage** → **Manifest** (bottom of that group).
   c. Set the version and **Save**. The property name depends on which manifest
      format the editor shows — the **Microsoft Graph** manifest nests it under
      `api`, the legacy **AAD Graph** manifest has it at the top level:

      ```json
      "api": { "requestedAccessTokenVersion": 2 }     // Microsoft Graph manifest
      "accessTokenAcceptedVersion": 2                  // AAD Graph (legacy) manifest
      ```
   d. Only **newly issued** tokens change; already-issued ones keep the v1 shape
      until they expire (~60–90 minutes). Re-request a token and decode it to
      confirm `ver: 2.0` before updating the resource-server configuration.
2. *App roles → Create app role*: **Display name** and — critically — **Value** must
   equal a role name your API's security config checks (for opentmf-cadenzaflow's
   defaults: `admin`; create `reader` / `writer` the same way if you use them);
   **Allowed member types**: Users/Groups → *Apply*.
3. Assign users to the role: *Identity → Applications → **Enterprise applications**
   → your app → Users and groups → Add user/group* → select the test user → select
   the `admin` role → *Assign*.

   > **Free-tier caveat:** assigning a *group* to an App Role requires Entra ID P1.
   > On the free tier, assign users individually.
4. (Only if the password-grant test below fails with a public-client error:)
   *Authentication → Advanced settings → Allow public client flows → Yes*.
   Confidential-client ROPC with the client secret normally works without it.

## 4. Application configuration

Plugin (Spring Boot yml of the embedding application; see the consuming app's docs
for its provider-selection mechanism — in opentmf-cadenzaflow:
`plugin.identity.provider: entra`):

```yaml
plugin.identity.entra:
  tenant-id: {TENANT_ID}
  client-id: {CLIENT_ID}
  client-secret: ${ENTRA_CLIENT_SECRET}
  administrator-group-name: camunda-admin
  cache-enabled: true
  # defaults: use-email-as-camunda-user-id=true, fallback-to-upn-when-mail-empty=true,
  # use-group-display-name-as-camunda-group-id=true, transitive-group-membership=true,
  # security-groups-only=true; sovereign clouds: authority-host, graph-base-url, graph-scope
```

Browser SSO (OIDC client registration; endpoint style — no discovery needed):

```yaml
spring.security.oauth2:
  client:
    registration:
      azure:
        client-id: {CLIENT_ID}
        client-secret: ${ENTRA_CLIENT_SECRET}
        authorization-grant-type: authorization_code
        redirect-uri: "{baseUrl}/login/oauth2/code/azure"
        scope: openid, profile, email
    provider:
      azure:
        authorization-uri: https://login.microsoftonline.com/{TENANT_ID}/oauth2/v2.0/authorize
        token-uri: https://login.microsoftonline.com/{TENANT_ID}/oauth2/v2.0/token
        jwk-set-uri: https://login.microsoftonline.com/{TENANT_ID}/discovery/v2.0/keys
        user-info-uri: https://graph.microsoft.com/oidc/userinfo
        user-name-attribute: email
```

REST API security (opentmf openid-rbac-security shown; adapt for other stacks —
the essentials are the JWKS URI, the expected issuer and audience, and mapping roles
from the `roles` claim):

```yaml
opentmf.security:
  issuers:
    - name: entra
      issuer: https://login.microsoftonline.com/{TENANT_ID}/v2.0
      jwk-set-uri: https://login.microsoftonline.com/{TENANT_ID}/discovery/v2.0/keys
      audiences: [ {CLIENT_ID} ]     # v2 tokens (§3.6); v1 mints api://{CLIENT_ID}
      user-claim: email
      authorities-claim: roles
```

> **Prefer the issuer list over the flat `opentmf.security.jwk-set-uri` form, even for a
> single provider.** The flat form validates the signature but neither `iss` nor `aud`,
> and one Entra tenant mints tokens for *every* application registered in it — so a token
> issued to an unrelated app in the same tenant verifies against the same JWKS and is
> accepted. Naming the issuer and the expected audience closes that. The two forms are
> mutually exclusive: declaring both fails the boot deliberately, so an application whose
> own defaults already set `opentmf.security.jwk-set-uri` must clear it (`""`) when it
> switches to `issuers`.

## 5. Verification runbook

### 5.1 Pre-checks via Graph (before starting the application)

```powershell
# tenant reachable (public endpoint, no auth)
curl.exe -s https://login.microsoftonline.com/{TENANT_ID}/v2.0/.well-known/openid-configuration

# app credentials + consent + directory data
$sec = [Environment]::GetEnvironmentVariable("ENTRA_CLIENT_SECRET","User")
$t = (curl.exe -s -X POST "https://login.microsoftonline.com/{TENANT_ID}/oauth2/v2.0/token" `
  -d "client_id={CLIENT_ID}" --data-urlencode "client_secret=$sec" `
  --data-urlencode "scope=https://graph.microsoft.com/.default" `
  -d "grant_type=client_credentials" | ConvertFrom-Json).access_token
curl.exe -s -H "Authorization: Bearer $t" "https://graph.microsoft.com/v1.0/users?`$select=displayName,mail,userPrincipalName"
curl.exe -s -H "Authorization: Bearer $t" "https://graph.microsoft.com/v1.0/groups?`$filter=displayName eq 'camunda-admin'"
```

Expected: a token (else §3.1/3.2 issues); the test user with **non-null `mail`**
(else §2.1 step 3); exactly one `camunda-admin` group, `securityEnabled: true`.

### 5.2 Application startup

The plugin logs prove the live Graph integration:

```
ENTRA-01001 PLUGIN ... activated on process engine default
ENTRA-01002 GRANT group camunda-admin[camunda-admin] ALL permissions on resource ...  (per resource)
```

A startup failure here means: group missing/misnamed, duplicate displayName, bad
credentials, or missing admin consent.

### 5.3 Browser SSO (Cockpit)

1. **Private/incognito window** — an existing Microsoft session may silently pick
   the wrong account (e.g. your mail-less admin), which surfaces as HTTP 500 with
   `Attribute value for 'email' cannot be null` in the app log.
2. Open `{BASE_URL}/app/cockpit` → Microsoft sign-in → *Use another account* → the
   test user.
3. First login: complete the forced password change — the password you choose here
   is the permanent one used by the curl tests.
4. Expected: Cockpit opens; user id = the mail value; admin rights via
   `camunda-admin`; logout routes through Entra's end-session page and back.

### 5.4 REST API with a user token

```powershell
# 1. user token FOR THE API AUDIENCE (ROPC - cloud-only, MFA-free test users ONLY)
$sec = [Environment]::GetEnvironmentVariable("ENTRA_CLIENT_SECRET","User")
$resp = curl.exe -s -X POST "https://login.microsoftonline.com/{TENANT_ID}/oauth2/v2.0/token" `
  -d "client_id={CLIENT_ID}" --data-urlencode "client_secret=$sec" `
  -d "grant_type=password" -d "username=cadenza-test@{TENANT_DOMAIN}" `
  --data-urlencode "password=<permanent password>" `
  --data-urlencode "scope=api://{CLIENT_ID}/access" | ConvertFrom-Json
$token = $resp.access_token

# 2. optional: paste $token into https://jwt.ms and check:
#    aud   = {CLIENT_ID} on v2, or api://{CLIENT_ID} on v1  (issued for YOUR api, not Graph)
#    iss   = https://login.microsoftonline.com/{TENANT_ID}/v2.0 on v2,
#            or https://sts.windows.net/{TENANT_ID}/ on v1    (see the token-version note in 3.6)
#    roles = ["admin"]              (the App Role assignment)
#    email = <the user's mail>      (requires the Access-token optional claim, 3.5)

# 3. call the engine REST API
curl.exe -s -H "Authorization: Bearer $token" {BASE_URL}/engine-rest/engine
curl.exe -s -H "Authorization: Bearer $token" {BASE_URL}/engine-rest/user
curl.exe -s -H "Authorization: Bearer $token" {BASE_URL}/engine-rest/group
curl.exe -s -H "Authorization: Bearer $token" {BASE_URL}/engine-rest/process-definition/count
```

`/user` and `/group` are the interesting ones: the engine forwards them through this
plugin to **live Graph** — you see the real directory (mail-less users appear under
their UPN).

Negative tests:

```powershell
curl.exe -s -o NUL -w "%{http_code}`n" {BASE_URL}/engine-rest/task                       # 401
curl.exe -s -o NUL -w "%{http_code}`n" -H "Authorization: Bearer garbage" {BASE_URL}/engine-rest/task  # 401
# role test: a token of a user with only a 'reader' App Role -> GET 200, POST/PUT/DELETE 403
```

Notes: access tokens live ~60–90 min (re-run step 1 on late 401s). The `scope` must
be the exposed API scope — a Graph-scoped token has the wrong audience and Graph
tokens are not validatable by third-party APIs at all. ROPC is a **test convenience
only**: it fails for MFA/federated accounts (`AADSTS50076`) and Microsoft
discourages it; real clients use the authorization-code flow (as the webapp does).

## 6. Troubleshooting (all observed live)

| Symptom | Cause | Fix |
|---|---|---|
| `AADSTS7000215 Invalid client secret` | Secret **ID** (GUID) used instead of the **Value** | §3.1 — new secret, copy the Value |
| `AADSTS50055` / `user_password_expired` (curl) | Temp password never changed interactively | One browser login (§5.3), then retry |
| HTTP 500 after Microsoft login; `Attribute value for 'email' cannot be null` | Signed in with a mail-less account (usually the `#EXT#` admin via silent SSO), or §3.3/§3.5 missing, or user's Email not set. The plugin's UPN fallback does **not** cover this — see the box in §2.1 | Incognito + *Use another account*; §2.1, §3.3, §3.5 |
| `AADSTS50011` redirect URI mismatch | URI absent or differs | §3.4, exact match |
| Startup: administrator group does not exist | Missing / not Security type / name typo | §2.2 |
| Startup or lookup: displayName not unique | Duplicate group names | Rename, or `use-group-display-name-as-camunda-group-id: false` |
| Boot fails: trust declared more than once | Both `opentmf.security.jwk-set-uri` and `issuers` set — often because the application ships one as a default | Keep `issuers`, clear the other (`OPENTMF_SECURITY_JWK_SET_URI: ""`); §4 REST block |
| REST 401 with a token | Wrong audience (Graph token) or API still validating another issuer's JWKS | `scope=api://{CLIENT_ID}/...`; §4 REST block |
| REST 401 only after enabling strict issuer/audience checks | v1↔v2 token-version mismatch: configured `iss`/`aud` do not match what the app actually mints | Decode a real token; align with §3.6 (v2 → `.../v2.0` + bare client id; v1 → `sts.windows.net/{tenant}/` + `api://{CLIENT_ID}`) |
| API audit shows an opaque GUID instead of the user | `email` optional claim declared for ID tokens only | Add it for the **Access** token type too (§3.5), or use `user-claim: oid` |
| REST 403 with a valid token | `roles` claim missing or names mismatch | App Role **Value** = API role name; assignment in *Enterprise applications*; `authorities-claim: roles` |
| Cannot assign group to App Role | Needs Entra ID P1 | Assign users directly |
| `AADSTS50076` on ROPC | MFA/conditional access on the account | Expected — use a clean test user or the auth-code flow |
| Webapp's built-in login form rejects everyone | By design: plugin is SSO-only | Browser SSO |

## 7. Security notes

- Client secret: env var / secret store only; rotate anything that leaked into chat
  or terminals, along with test-user passwords shared during setup.
- Graph permissions are read-only by design.
- Deprovisioning and group changes propagate per the plugin cache TTL
  (`cache-expiration-timeout`, default 15 min) and token lifetimes.
