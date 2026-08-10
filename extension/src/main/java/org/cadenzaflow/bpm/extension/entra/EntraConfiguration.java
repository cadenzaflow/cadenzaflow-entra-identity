package org.cadenzaflow.bpm.extension.entra;

/**
 * Configuration properties of the Entra ID identity provider plugin.
 *
 * <p>Property names deliberately mirror the cadenzaflow-keycloak plugin's style so that
 * switching between the two plugins is a familiar exercise.</p>
 */
public class EntraConfiguration {

  /** Entra ID tenant (directory) id. Mandatory. */
  protected String tenantId;

  /** Client id of the app registration used for Microsoft Graph access. Mandatory. */
  protected String clientId;

  /** Client secret of the app registration. Mandatory. */
  protected String clientSecret;

  /** Authority host; override for sovereign clouds (e.g. login.microsoftonline.us). */
  protected String authorityHost = "https://login.microsoftonline.com";

  /** Microsoft Graph base URL; override for sovereign clouds. */
  protected String graphBaseUrl = "https://graph.microsoft.com/v1.0";

  /** OAuth2 scope requested for the client-credentials token. */
  protected String graphScope = "https://graph.microsoft.com/.default";

  /**
   * Whether to use the Entra {@code mail} attribute as engine user id.
   * Mutually exclusive with {@code useUpnAsCamundaUserId}. When both are false, the
   * immutable Entra object id is used.
   */
  protected boolean useEmailAsCamundaUserId = true;

  /** Whether to use the {@code userPrincipalName} as engine user id. */
  protected boolean useUpnAsCamundaUserId = false;

  /**
   * In email mode: fall back to the userPrincipalName when a user has no mail attribute
   * (guests, accounts without Exchange). Applies to user id mapping and lookups.
   */
  protected boolean fallbackToUpnWhenMailEmpty = true;

  /**
   * Whether to use the group displayName as engine group id (default). Requires unique
   * display names; duplicates fail deterministically. When false, object ids are used.
   */
  protected boolean useGroupDisplayNameAsCamundaGroupId = true;

  /** Resolve group memberships transitively (nested groups grant like direct ones). */
  protected boolean transitiveGroupMembership = true;

  /** Restrict group handling to security groups (excludes M365/distribution groups). */
  protected boolean securityGroupsOnly = true;

  /** Name of the administrator group; granted ALL permissions when authorization is enabled. */
  protected String administratorGroupName;

  /** Id of the administrator user; granted ALL permissions when authorization is enabled. */
  protected String administratorUserId;

  /** Whether to enable engine-side authorization checks on user/group query results. */
  protected boolean authorizationCheckEnabled = true;

  /** Maximum pooled HTTP connections towards Microsoft Graph. */
  protected int maxHttpConnections = 50;

  /** Maximum result size of Graph queries (mapped to {@code $top}, capped at 999 by Graph). */
  protected int maxResultSize = 250;

  /** Maximum retries when Graph throttles with HTTP 429. */
  protected int maxThrottlingRetries = 2;

  /** Upper bound in seconds honored from a 429 Retry-After header. */
  protected int maxThrottlingWaitSeconds = 10;

  /** Whether to cache user/group query results. */
  protected boolean cacheEnabled = false;

  /** Maximum size of the query cache. */
  protected int maxCacheSize = 500;

  /** Expiration timeout of cached query results in minutes. */
  protected int cacheExpirationTimeoutMin = 15;

  // getters / setters ///////////////////////////////////////////////////////

  public String getTenantId() {
    return tenantId;
  }

  public void setTenantId(String tenantId) {
    this.tenantId = tenantId;
  }

  public String getClientId() {
    return clientId;
  }

  public void setClientId(String clientId) {
    this.clientId = clientId;
  }

  public String getClientSecret() {
    return clientSecret;
  }

  public void setClientSecret(String clientSecret) {
    this.clientSecret = clientSecret;
  }

  public String getAuthorityHost() {
    return authorityHost;
  }

  public void setAuthorityHost(String authorityHost) {
    this.authorityHost = trimTrailingSlash(authorityHost);
  }

  public String getGraphBaseUrl() {
    return graphBaseUrl;
  }

  public void setGraphBaseUrl(String graphBaseUrl) {
    this.graphBaseUrl = trimTrailingSlash(graphBaseUrl);
  }

  public String getGraphScope() {
    return graphScope;
  }

  public void setGraphScope(String graphScope) {
    this.graphScope = graphScope;
  }

  public boolean isUseEmailAsCamundaUserId() {
    return useEmailAsCamundaUserId;
  }

  public void setUseEmailAsCamundaUserId(boolean useEmailAsCamundaUserId) {
    this.useEmailAsCamundaUserId = useEmailAsCamundaUserId;
  }

  public boolean isUseUpnAsCamundaUserId() {
    return useUpnAsCamundaUserId;
  }

  public void setUseUpnAsCamundaUserId(boolean useUpnAsCamundaUserId) {
    this.useUpnAsCamundaUserId = useUpnAsCamundaUserId;
  }

  public boolean isFallbackToUpnWhenMailEmpty() {
    return fallbackToUpnWhenMailEmpty;
  }

  public void setFallbackToUpnWhenMailEmpty(boolean fallbackToUpnWhenMailEmpty) {
    this.fallbackToUpnWhenMailEmpty = fallbackToUpnWhenMailEmpty;
  }

  public boolean isUseGroupDisplayNameAsCamundaGroupId() {
    return useGroupDisplayNameAsCamundaGroupId;
  }

  public void setUseGroupDisplayNameAsCamundaGroupId(boolean useGroupDisplayNameAsCamundaGroupId) {
    this.useGroupDisplayNameAsCamundaGroupId = useGroupDisplayNameAsCamundaGroupId;
  }

  public boolean isTransitiveGroupMembership() {
    return transitiveGroupMembership;
  }

  public void setTransitiveGroupMembership(boolean transitiveGroupMembership) {
    this.transitiveGroupMembership = transitiveGroupMembership;
  }

  public boolean isSecurityGroupsOnly() {
    return securityGroupsOnly;
  }

  public void setSecurityGroupsOnly(boolean securityGroupsOnly) {
    this.securityGroupsOnly = securityGroupsOnly;
  }

  public String getAdministratorGroupName() {
    return administratorGroupName;
  }

  public void setAdministratorGroupName(String administratorGroupName) {
    this.administratorGroupName = administratorGroupName;
  }

  public String getAdministratorUserId() {
    return administratorUserId;
  }

  public void setAdministratorUserId(String administratorUserId) {
    this.administratorUserId = administratorUserId;
  }

  public boolean isAuthorizationCheckEnabled() {
    return authorizationCheckEnabled;
  }

  public void setAuthorizationCheckEnabled(boolean authorizationCheckEnabled) {
    this.authorizationCheckEnabled = authorizationCheckEnabled;
  }

  public int getMaxHttpConnections() {
    return maxHttpConnections;
  }

  public void setMaxHttpConnections(int maxHttpConnections) {
    this.maxHttpConnections = maxHttpConnections;
  }

  public int getMaxResultSize() {
    return maxResultSize;
  }

  public void setMaxResultSize(int maxResultSize) {
    this.maxResultSize = maxResultSize;
  }

  public int getMaxThrottlingRetries() {
    return maxThrottlingRetries;
  }

  public void setMaxThrottlingRetries(int maxThrottlingRetries) {
    this.maxThrottlingRetries = maxThrottlingRetries;
  }

  public int getMaxThrottlingWaitSeconds() {
    return maxThrottlingWaitSeconds;
  }

  public void setMaxThrottlingWaitSeconds(int maxThrottlingWaitSeconds) {
    this.maxThrottlingWaitSeconds = maxThrottlingWaitSeconds;
  }

  public boolean isCacheEnabled() {
    return cacheEnabled;
  }

  public void setCacheEnabled(boolean cacheEnabled) {
    this.cacheEnabled = cacheEnabled;
  }

  public int getMaxCacheSize() {
    return maxCacheSize;
  }

  public void setMaxCacheSize(int maxCacheSize) {
    this.maxCacheSize = maxCacheSize;
  }

  public int getCacheExpirationTimeoutMin() {
    return cacheExpirationTimeoutMin;
  }

  public void setCacheExpirationTimeoutMin(int cacheExpirationTimeoutMin) {
    this.cacheExpirationTimeoutMin = cacheExpirationTimeoutMin;
  }

  private static String trimTrailingSlash(String url) {
    if (url != null && url.endsWith("/")) {
      return url.substring(0, url.length() - 1);
    }
    return url;
  }
}
