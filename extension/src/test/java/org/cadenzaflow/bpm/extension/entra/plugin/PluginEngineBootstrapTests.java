package org.cadenzaflow.bpm.extension.entra.plugin;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.util.List;
import org.cadenzaflow.bpm.engine.ProcessEngine;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.identity.User;
import org.cadenzaflow.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;

/**
 * Boots a real in-memory engine with the plugin mounted: covers the full bootstrap
 * (preInit wiring, admin resolution and authorization grants in postProcessEngineBuild)
 * and identity queries through a genuine engine command context.
 */
@WireMockTest
@TestInstance(Lifecycle.PER_CLASS)
class PluginEngineBootstrapTests {

  private static final String EMAIL = "gokhan.demir@pia-team.com";

  private ProcessEngine engine;

  @BeforeAll
  void bootEngine(WireMockRuntimeInfo wm) {
    registerStubs();

    EntraIdentityProviderPlugin plugin = new EntraIdentityProviderPlugin();
    plugin.setTenantId("t");
    plugin.setClientId("c");
    plugin.setClientSecret("s");
    plugin.setAuthorityHost(wm.getHttpBaseUrl());
    plugin.setGraphBaseUrl(wm.getHttpBaseUrl() + "/v1.0");
    plugin.setAdministratorGroupName("camunda-admin");
    plugin.setAdministratorUserId(EMAIL);
    // no authenticated user in these tests; engine-level grants are asserted separately
    plugin.setAuthorizationCheckEnabled(false);
    plugin.setCustomHttpRequestInterceptors(List.of());

    StandaloneInMemProcessEngineConfiguration configuration =
        new StandaloneInMemProcessEngineConfiguration();
    configuration.setProcessEngineName("entra-bootstrap-test");
    configuration.setJdbcUrl("jdbc:h2:mem:entra-bootstrap;DB_CLOSE_DELAY=-1");
    configuration.setAuthorizationEnabled(true);
    configuration.setJobExecutorActivate(false);
    configuration.getProcessEnginePlugins().add(plugin);

    engine = configuration.buildProcessEngine();
  }

  /** The WireMock Jupiter extension resets stubs between tests; re-register each time. */
  @org.junit.jupiter.api.BeforeEach
  void registerStubs() {
    stubFor(post(urlPathEqualTo("/t/oauth2/v2.0/token")).willReturn(okJson(
        "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .withQueryParam("$filter",
            equalTo("displayName eq 'camunda-admin' and securityEnabled eq true"))
        .willReturn(okJson("{\"value\":[{\"id\":\"g-admin\",\"displayName\":\"camunda-admin\","
            + "\"securityEnabled\":true}]}")));
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq '" + EMAIL + "'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u-1\",\"mail\":\"" + EMAIL + "\","
            + "\"givenName\":\"Gokhan\",\"surname\":\"Demir\"}]}")));
    stubFor(get(urlPathEqualTo("/v1.0/users/u-1/transitiveMemberOf/microsoft.graph.group"))
        .willReturn(okJson("{\"value\":[{\"id\":\"g-admin\",\"displayName\":\"camunda-admin\","
            + "\"securityEnabled\":true}]}")));
  }

  @AfterAll
  void shutdown() {
    if (engine != null) {
      engine.close();
    }
  }

  @Test
  void bootstrapGrantsAdminAuthorizationsForGroupAndUser() {
    assertTrue(engine.getAuthorizationService().createAuthorizationQuery()
        .groupIdIn("camunda-admin").count() > 0);
    assertTrue(engine.getAuthorizationService().createAuthorizationQuery()
        .userIdIn(EMAIL).count() > 0);
  }

  @Test
  void engineResolvesUserAndGroupsThroughARealCommandContext() {
    User user = engine.getIdentityService().createUserQuery().userId(EMAIL).singleResult();
    assertNotNull(user);
    assertEquals("Gokhan", user.getFirstName());

    List<Group> groups =
        engine.getIdentityService().createGroupQuery().groupMember(EMAIL).list();
    assertEquals(1, groups.size());
    assertEquals("camunda-admin", groups.get(0).getId());

    assertNotNull(engine.getIdentityService().createUserQuery());
    assertNotNull(engine.getIdentityService().createGroupQuery());
    assertNotNull(engine.getIdentityService().createTenantQuery());
    assertEquals(0, engine.getIdentityService().createTenantQuery().count());
  }

  @Test
  void passwordLoginIsRejectedThroughTheEngine() {
    assertFalse(engine.getIdentityService().checkPassword(EMAIL, "secret"));
  }
}
