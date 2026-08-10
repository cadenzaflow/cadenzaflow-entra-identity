package org.cadenzaflow.bpm.extension.entra;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.cadenzaflow.bpm.engine.identity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.cadenzaflow.bpm.extension.entra.cache.CacheConfiguration;
import org.cadenzaflow.bpm.extension.entra.cache.CaffeineCache;
import org.cadenzaflow.bpm.extension.entra.cache.PassThroughCache;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;

/**
 * Verifies the cadenzaflow.identity.* meter family: Graph request timer, token counter,
 * truncation counter and cache hit/miss counters, recorded via Metrics.globalRegistry.
 */
@WireMockTest
class MetricsTests {

  private static final String EMAIL = "user@x";

  private SimpleMeterRegistry registry;
  private EntraConfiguration configuration;
  private GraphRestClient restClient;
  private GraphTokenProvider tokenProvider;
  private GraphUserService userService;
  private GraphGroupService groupService;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wm) {
    registry = new SimpleMeterRegistry();
    Metrics.addRegistry(registry);

    configuration = new EntraConfiguration();
    configuration.setTenantId("t");
    configuration.setClientId("c");
    configuration.setClientSecret("s");
    configuration.setAuthorityHost(wm.getHttpBaseUrl());
    configuration.setGraphBaseUrl(wm.getHttpBaseUrl() + "/v1.0");
    restClient = new GraphRestClient();
    restClient.setConfiguration(configuration);
    tokenProvider = new GraphTokenProvider(configuration, restClient);
    userService = new GraphUserService(configuration, restClient, tokenProvider);
    groupService = new GraphGroupService(configuration, restClient, tokenProvider);

    stubFor(post(urlPathEqualTo("/t/oauth2/v2.0/token")).willReturn(okJson(
        "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq '" + EMAIL + "'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u1\",\"mail\":\"" + EMAIL + "\"}]}")));
  }

  @AfterEach
  void tearDown() {
    Metrics.removeRegistry(registry);
    registry.close();
  }

  private double count(String name, String... tags) {
    var counter = registry.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  void graphRequestsAndTokenRequestsAreRecorded() {
    EntraUserQuery query = new EntraUserQuery();
    query.userId(EMAIL);
    userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));

    assertEquals(1.0, count("cadenzaflow.identity.token.requests"));
    var timer = registry.find("cadenzaflow.identity.graph.requests")
        .tag("outcome", "success").timer();
    assertTrue(timer != null && timer.count() >= 1, "graph request timer recorded");
  }

  @Test
  void truncationIsCounted(WireMockRuntimeInfo wm) {
    configuration.setMaxResultSize(1);
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"g-1\",\"displayName\":\"grp-a\",\"securityEnabled\":true}],"
            + "\"@odata.nextLink\":\"" + wm.getHttpBaseUrl() + "/v1.0/groups-page2\"}")));

    groupService.requestGroupsWithoutUserId(CacheableEntraGroupQuery.of(new EntraGroupQuery()));

    assertEquals(1.0, count("cadenzaflow.identity.query.truncations"));
  }

  @Test
  void cacheHitAndMissAreCounted() {
    configuration.setCacheEnabled(true);
    EntraIdentityProviderSession session = new EntraIdentityProviderSession(configuration,
        restClient, tokenProvider,
        new CaffeineCache<>(CacheConfiguration.from(configuration)),
        new PassThroughCache<>());

    EntraUserQuery first = new EntraUserQuery();
    first.userId(EMAIL);
    List<User> users = session.findUserByQueryCriteria(first);
    assertEquals(1, users.size());
    EntraUserQuery second = new EntraUserQuery();
    second.userId(EMAIL);
    session.findUserByQueryCriteria(second);

    assertEquals(1.0, count("cadenzaflow.identity.cache", "cache", "user", "result", "miss"));
    assertEquals(1.0, count("cadenzaflow.identity.cache", "cache", "user", "result", "hit"));
  }
}
