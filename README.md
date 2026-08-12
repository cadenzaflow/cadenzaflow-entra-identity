# cadenzaflow-entra-identity

CadenzaFlow identity provider plugin for **Microsoft Entra ID** (formerly Azure AD),
backed by the **Microsoft Graph API**. It mirrors the scope of the
`cadenzaflow-keycloak` identity plugin: user and group resolution at login, group
memberships for authorization checks, and user/group enumeration for the
Cockpit/Tasklist/Admin webapps.

The engine's identity SPI is a lazy, read-only facade: there is no background
synchronization. Graph is called at plugin startup (resolving the administrator
group), at login (user + memberships), during authorization checks (cached), and when
users/groups are explicitly enumerated.

## SSO-only

`checkPassword` always returns `false`: Entra ID's resource-owner-password grant
(ROPC) is a legacy flow rejected for MFA / conditional-access / federated accounts and
is intentionally not supported. Users authenticate through the OIDC login of the
embedding application (e.g. [opentmf-cadenzaflow](https://github.com/opentmf/opentmf-cadenzaflow)).

## Complete setup & testing guide

See **[docs/setup-and-testing-guide.md](docs/setup-and-testing-guide.md)** for the
full click-by-click walkthrough: tenant creation, users/groups, app registration
(secret, permissions, consents, redirect URI, email claim, App Roles), application
configuration, the verification runbook (browser SSO + REST API curls) and a
troubleshooting table of live-observed errors.

## App registration prerequisites

- **Application permissions** (client credentials): `User.Read.All`,
  `GroupMember.Read.All` — with admin consent granted.
- A client secret (certificate support is a planned enhancement).

## Usage

Two artifacts, one set of sources. Pick the one that matches the Spring
generation your application runs — Spring 7 changed binary signatures the
6-compiled classes depend on (`HttpHeaders` no longer implements
`MultiValueMap`, so the `HttpEntity` constructors take `HttpHeaders` now), so
the wrong one fails at runtime with `IncompatibleClassChangeError`.

| Your runtime | Artifact | Built for |
|---|---|---|
| CadenzaFlow Run / Tomcat distribution, Spring Boot 3.x (Spring Framework 6) | `cadenzaflow-entra-identity` | Java 17, spring-web 6, httpclient5 |
| Spring Boot 4 / the `cadenzaflow-bpm-spring-boot-starter-4` family (Spring Framework 7) | `cadenzaflow-entra-identity-4` | Java 17, spring-web 7, httpclient5 |
| Runtimes still on JDK 11 / Spring Framework 5.3 | `cadenzaflow-entra-identity-java11` | Java 11, spring-web 5.3, httpclient4 |

Platform 1.2.1 ships Spring Boot 3.5 / Spring Framework 6.2 in its Run and
Tomcat distributions, so that is the primary artifact.

```xml
<dependency>
  <groupId>org.cadenzaflow.bpm.extension</groupId>
  <artifactId>cadenzaflow-entra-identity</artifactId>
  <version>1.1.0</version>
</dependency>
```

Spring Boot configuration (the plugin bean is an engine `ProcessEnginePlugin`):

```yaml
plugin.identity.entra:
  tenant-id: <directory (tenant) id>
  client-id: <app registration client id>
  client-secret: <secret>
  use-email-as-camunda-user-id: true       # engine user id = mail attribute
  fallback-to-upn-when-mail-empty: true    # directory lookup only — does NOT make a
                                           # mail-less account able to sign in, see
                                           # docs/setup-and-testing-guide.md §2.1
  use-group-display-name-as-camunda-group-id: true   # readable group ids; must be unique
  transitive-group-membership: true        # nested Entra groups grant like direct ones
  security-groups-only: true
  administrator-group-name: camunda-admin
  cache-enabled: true
```

Notes:

- **Group ids are Entra group display names** by default (matching configs like
  `administrator-group-name: camunda-admin`). Display names must be unique; duplicates
  fail deterministically at resolution time. Set
  `use-group-display-name-as-camunda-group-id: false` to use immutable object ids.
- In email mode, ensure users' `mail` attribute matches the `email` claim your OIDC
  login uses (Entra's `userPrincipalName` is often not the mail address).
- The plugin honors Graph throttling (HTTP 429 + `Retry-After`) with bounded retries
  and follows `@odata.nextLink` paging.
- The engine mounts exactly **one** identity provider — do not enable this plugin
  together with the Keycloak identity plugin.
- Sovereign clouds: override `authority-host`, `graph-base-url` and `graph-scope`.

## Build

```bash
mvn clean verify
```

Tests run against a WireMock-simulated Graph — no network or Docker required.
