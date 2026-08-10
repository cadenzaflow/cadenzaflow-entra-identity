package org.cadenzaflow.bpm.extension.entra;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.cadenzaflow.bpm.engine.identity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.cadenzaflow.bpm.extension.entra.cache.CaffeineCache;
import org.cadenzaflow.bpm.extension.entra.cache.PassThroughCache;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;

/**
 * M3 coverage: query cache behavior (hit, expiry), token re-acquisition on expiry,
 * and the 401 retry-once with token invalidation.
 */
@WireMockTest
class CacheAndTokenLifecycleTests {

  private static final String EMAIL = "user@x";

  private EntraConfiguration configuration;
  private GraphRestClient restClient;
  private GraphTokenProvider tokenProvider;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wm) {
    configuration = new EntraConfiguration();
    configuration.setTenantId("t");
    configuration.setClientId("c");
    configuration.setClientSecret("s");
    configuration.setAuthorityHost(wm.getHttpBaseUrl());
    configuration.setGraphBaseUrl(wm.getHttpBaseUrl() + "/v1.0");

    restClient = new GraphRestClient();
    restClient.setConfiguration(configuration);
    tokenProvider = new GraphTokenProvider(configuration, restClient);
  }

  private void stubToken(long expiresInSeconds) {
    stubFor(post(urlPathEqualTo("/t/oauth2/v2.0/token")).willReturn(okJson(
        "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":"
            + expiresInSeconds + "}")));
  }

  private void stubUserByMail() {
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq '" + EMAIL + "'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u1\",\"mail\":\"" + EMAIL + "\"}]}")));
  }

  @Test
  void sessionUsesQueryCacheAcrossIdenticalQueries() {
    stubToken(3600);
    stubUserByMail();

    EntraIdentityProviderSession session = new EntraIdentityProviderSession(configuration,
        restClient, tokenProvider,
        new CaffeineCache<>(org.cadenzaflow.bpm.extension.entra.cache.CacheConfiguration.from(
            enableCache(configuration))),
        new PassThroughCache<>());

    EntraUserQuery query = new EntraUserQuery();
    query.userId(EMAIL);
    List<User> first = session.findUserByQueryCriteria(query);
    EntraUserQuery query2 = new EntraUserQuery();
    query2.userId(EMAIL);
    List<User> second = session.findUserByQueryCriteria(query2);

    assertEquals(1, first.size());
    assertEquals(1, second.size());
    // only ONE Graph round trip despite two identical queries
    verify(exactly(1), getRequestedFor(urlPathEqualTo("/v1.0/users")));
  }

  private static EntraConfiguration enableCache(EntraConfiguration c) {
    c.setCacheEnabled(true);
    return c;
  }

  @Test
  void caffeineCacheExpiresEntriesAfterConfiguredTimeout() {
    EntraConfiguration c = new EntraConfiguration();
    c.setCacheEnabled(true);
    c.setMaxCacheSize(10);
    c.setCacheExpirationTimeoutMin(15);

    AtomicLong fakeTime = new AtomicLong(0);
    CaffeineCache<String, String> cache = new CaffeineCache<>(
        org.cadenzaflow.bpm.extension.entra.cache.CacheConfiguration.from(c),
        fakeTime::get);

    AtomicInteger computations = new AtomicInteger();
    cache.getOrCompute("k", key -> "v" + computations.incrementAndGet());
    cache.getOrCompute("k", key -> "v" + computations.incrementAndGet());
    assertEquals(1, computations.get());

    // advance beyond the 15-minute expiry
    fakeTime.addAndGet(Duration.ofMinutes(16).toNanos());
    cache.cleanUp();
    cache.getOrCompute("k", key -> "v" + computations.incrementAndGet());
    assertEquals(2, computations.get());
  }

  @Test
  void expiredTokenIsReacquiredPerRequest() {
    // expires_in=1s minus the 60s skew -> token counts as expired immediately
    stubToken(1);
    stubUserByMail();
    GraphUserService userService = new GraphUserService(configuration, restClient, tokenProvider);

    EntraUserQuery query = new EntraUserQuery();
    query.userId(EMAIL);
    userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));
    userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));

    verify(exactly(2), postRequestedFor(urlPathEqualTo("/t/oauth2/v2.0/token")));
  }

  @Test
  void unauthorizedResponseTriggersSingleRetryWithFreshToken() {
    stubToken(3600);
    stubFor(get(urlPathEqualTo("/v1.0/users")).inScenario("auth")
        .whenScenarioStateIs(Scenario.STARTED)
        .willReturn(aResponse().withStatus(401))
        .willSetStateTo("retried"));
    stubFor(get(urlPathEqualTo("/v1.0/users")).inScenario("auth")
        .whenScenarioStateIs("retried")
        .willReturn(okJson("{\"value\":[{\"id\":\"u1\",\"mail\":\"" + EMAIL + "\"}]}")));

    GraphUserService userService = new GraphUserService(configuration, restClient, tokenProvider);
    EntraUserQuery query = new EntraUserQuery();
    query.userId(EMAIL);
    List<User> users = userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));

    assertEquals(1, users.size());
    // initial token + re-acquisition after the 401
    verify(exactly(2), postRequestedFor(urlPathEqualTo("/t/oauth2/v2.0/token")));
  }
}
