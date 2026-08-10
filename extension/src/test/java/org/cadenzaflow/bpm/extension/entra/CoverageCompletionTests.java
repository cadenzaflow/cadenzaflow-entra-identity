package org.cadenzaflow.bpm.extension.entra;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.util.List;
import org.cadenzaflow.bpm.engine.BadUserRequestException;
import org.cadenzaflow.bpm.engine.impl.Page;
import org.cadenzaflow.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.cadenzaflow.bpm.extension.entra.cache.PassThroughCache;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;
import org.cadenzaflow.bpm.extension.entra.metrics.EntraIdentityMetrics;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.http.HttpEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;

/**
 * Closes unit-coverage gaps outside the main Graph flows: the session factory, query
 * execution through the engine's command-context seam, the tenant query, the pooled
 * client builder, advanced-query headers, the configuration surface, the no-op metrics
 * and the coded logger.
 */
@WireMockTest
class CoverageCompletionTests {

  private static final String EMAIL = "user@x";

  private EntraConfiguration configuration;
  private EntraIdentityProviderSession session;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wm) {
    configuration = new EntraConfiguration();
    configuration.setTenantId("t");
    configuration.setClientId("c");
    configuration.setClientSecret("s");
    configuration.setAuthorityHost(wm.getHttpBaseUrl());
    configuration.setGraphBaseUrl(wm.getHttpBaseUrl() + "/v1.0");
    GraphRestClient restClient = new GraphRestClient();
    restClient.setConfiguration(configuration);
    GraphTokenProvider tokenProvider = new GraphTokenProvider(configuration, restClient);
    session = new EntraIdentityProviderSession(configuration, restClient, tokenProvider,
        new PassThroughCache<>(), new PassThroughCache<>());

    stubFor(post(urlPathEqualTo("/t/oauth2/v2.0/token")).willReturn(okJson(
        "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq '" + EMAIL + "'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u1\",\"mail\":\"" + EMAIL + "\"}]}")));
  }

  private CommandContext commandContextFor(EntraIdentityProviderSession provider) {
    CommandContext commandContext = mock(CommandContext.class);
    when(commandContext.getReadOnlyIdentityProvider()).thenReturn(provider);
    return commandContext;
  }

  @Test
  void factoryExposesSessionTypeAndOpensSessions() {
    EntraIdentityProviderFactory factory =
        new EntraIdentityProviderFactory(configuration, List.of());
    assertEquals(ReadOnlyIdentityProvider.class, factory.getSessionType());
    assertInstanceOf(EntraIdentityProviderSession.class, factory.openSession());
    assertDoesNotThrow(factory::clearCache);
  }

  @Test
  void userQueryExecutesThroughTheCommandContextSeam() {
    CommandContext commandContext = commandContextFor(session);
    EntraUserQuery query = (EntraUserQuery) session.createUserQuery(commandContext);
    query.userId(EMAIL);

    assertEquals(1, query.executeList(commandContext, new Page(0, 10)).size());
    assertEquals(1, query.executeCount(commandContext));
  }

  @Test
  void groupQueryExecutesThroughTheCommandContextSeam(WireMockRuntimeInfo wm) {
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .willReturn(okJson("{\"value\":[{\"id\":\"g1\",\"displayName\":\"grp\","
            + "\"securityEnabled\":true}]}")));
    CommandContext commandContext = commandContextFor(session);
    EntraGroupQuery query = (EntraGroupQuery) session.createGroupQuery(commandContext);

    assertEquals(1, query.executeList(commandContext, new Page(0, 10)).size());
    assertEquals(1, query.executeCount(commandContext));
  }

  @Test
  void tenantQueriesAreEmptyAndTenantLookupIsNull() {
    EntraTenantQuery query = new EntraTenantQuery();
    assertEquals(0, query.executeCount(null));
    assertTrue(query.executeList(null, new Page(0, 10)).isEmpty());
    assertNull(session.findTenantById("any"));
    assertDoesNotThrow(session::flush);
    assertDoesNotThrow(session::close);
  }

  @Test
  void unsupportedQueryFeaturesFailExplicitly() {
    assertThrows(UnsupportedOperationException.class,
        () -> new EntraUserQuery().memberOfTenant("t"));
    assertThrows(UnsupportedOperationException.class,
        () -> new EntraUserQuery().potentialStarter("p"));
    assertThrows(UnsupportedOperationException.class,
        () -> new EntraGroupQuery().memberOfTenant("t"));
    assertThrows(BadUserRequestException.class, session::createNativeUserQuery);
  }

  @Test
  void pooledClientIsBackedByApacheHttpComponents() {
    GraphRestClient pooled = GraphRestClient.createPooled(configuration);
    assertInstanceOf(HttpComponentsClientHttpRequestFactory.class, pooled.getRequestFactory());
  }

  @Test
  void advancedQueriesCarryTheEventualConsistencyHeader(WireMockRuntimeInfo wm) {
    GraphRestClient restClient = new GraphRestClient();
    restClient.setConfiguration(configuration);
    GraphTokenProvider tokenProvider = new GraphTokenProvider(configuration, restClient);

    HttpEntity<String> plain = tokenProvider.createApiRequestEntity(false);
    HttpEntity<String> advanced = tokenProvider.createApiRequestEntity(true);

    assertNull(plain.getHeaders().getFirst("ConsistencyLevel"));
    assertEquals("eventual", advanced.getHeaders().getFirst("ConsistencyLevel"));
  }

  @Test
  void configurationSurfaceRoundTrips() {
    EntraConfiguration c = new EntraConfiguration();
    c.setTenantId("t");
    c.setClientId("c");
    c.setClientSecret("s");
    c.setAuthorityHost("https://login.example/");
    c.setGraphBaseUrl("https://graph.example/v1.0/");
    c.setGraphScope("scope");
    c.setUseEmailAsCamundaUserId(false);
    c.setUseUpnAsCamundaUserId(true);
    c.setFallbackToUpnWhenMailEmpty(false);
    c.setUseGroupDisplayNameAsCamundaGroupId(false);
    c.setTransitiveGroupMembership(false);
    c.setSecurityGroupsOnly(false);
    c.setAdministratorGroupName("admins");
    c.setAdministratorUserId("root");
    c.setAuthorizationCheckEnabled(false);
    c.setMaxHttpConnections(7);
    c.setMaxResultSize(9);
    c.setMaxThrottlingRetries(3);
    c.setMaxThrottlingWaitSeconds(4);
    c.setCacheEnabled(true);
    c.setMaxCacheSize(11);
    c.setCacheExpirationTimeoutMin(12);

    assertEquals("t", c.getTenantId());
    assertEquals("c", c.getClientId());
    assertEquals("s", c.getClientSecret());
    // trailing slashes are normalized away
    assertEquals("https://login.example", c.getAuthorityHost());
    assertEquals("https://graph.example/v1.0", c.getGraphBaseUrl());
    assertEquals("scope", c.getGraphScope());
    assertTrue(!c.isUseEmailAsCamundaUserId() && c.isUseUpnAsCamundaUserId());
    assertTrue(!c.isFallbackToUpnWhenMailEmpty() && !c.isUseGroupDisplayNameAsCamundaGroupId());
    assertTrue(!c.isTransitiveGroupMembership() && !c.isSecurityGroupsOnly());
    assertEquals("admins", c.getAdministratorGroupName());
    assertEquals("root", c.getAdministratorUserId());
    assertTrue(!c.isAuthorizationCheckEnabled());
    assertEquals(7, c.getMaxHttpConnections());
    assertEquals(9, c.getMaxResultSize());
    assertEquals(3, c.getMaxThrottlingRetries());
    assertEquals(4, c.getMaxThrottlingWaitSeconds());
    assertTrue(c.isCacheEnabled());
    assertEquals(11, c.getMaxCacheSize());
    assertEquals(12, c.getCacheExpirationTimeoutMin());
  }

  @Test
  void noopMetricsAndLoggerSmoke() {
    EntraIdentityMetrics noop = EntraIdentityMetrics.NOOP;
    assertDoesNotThrow(() -> {
      noop.recordGraphRequest(1L, "success");
      noop.graphThrottled();
      noop.unauthorizedRetry();
      noop.tokenRequested();
      noop.queryTruncated();
      noop.cacheAccess("user", true);
    });
    assertNotNull(EntraIdentityMetrics.instance());

    EntraPluginLogger log = EntraPluginLogger.INSTANCE;
    assertDoesNotThrow(() -> {
      log.grantUserPermissions("root", "Application");
      log.missingConfigurationParameter("x");
      log.activationError("Plugin", "default", "boom");
      log.requestTokenFailed(new IllegalStateException("t"));
      log.userQueryFilter("f");
      log.groupQueryFilter("f");
      log.userNotFound("u", new IllegalStateException("nf"));
      log.userQueryResult("[]");
      log.groupQueryResult("[]");
    });
  }
}
