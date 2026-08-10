package org.cadenzaflow.bpm.extension.entra;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.List;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.identity.User;
import org.cadenzaflow.bpm.engine.impl.identity.IdentityProviderException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.cadenzaflow.bpm.extension.entra.cache.PassThroughCache;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;

/**
 * Graph interaction tests against a WireMock-simulated Microsoft Graph / token endpoint.
 * Covers the login path (user by email + transitive groups), id mapping rules, the
 * displayName uniqueness guard, 429 throttling retries and the SSO-only password policy.
 */
@WireMockTest
class GraphServicesWireMockTests {

  private static final String EMAIL = "gokhan.demir@pia-team.com";

  private EntraConfiguration configuration;
  private GraphRestClient restClient;
  private GraphTokenProvider tokenProvider;
  private GraphUserService userService;
  private GraphGroupService groupService;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wm) {
    configuration = new EntraConfiguration();
    configuration.setTenantId("test-tenant");
    configuration.setClientId("client");
    configuration.setClientSecret("secret");
    configuration.setAuthorityHost(wm.getHttpBaseUrl());
    configuration.setGraphBaseUrl(wm.getHttpBaseUrl() + "/v1.0");
    configuration.setGraphScope("https://graph.microsoft.com/.default");
    configuration.setAdministratorGroupName("camunda-admin");

    restClient = new GraphRestClient();
    restClient.setConfiguration(configuration);
    tokenProvider = new GraphTokenProvider(configuration, restClient);
    userService = new GraphUserService(configuration, restClient, tokenProvider);
    groupService = new GraphGroupService(configuration, restClient, tokenProvider);

    stubFor(post(urlPathEqualTo("/test-tenant/oauth2/v2.0/token")).willReturn(okJson(
        "{\"access_token\":\"test-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
  }

  private EntraUserQuery userQuery() {
    return new EntraUserQuery();
  }

  private EntraGroupQuery groupQuery() {
    return new EntraGroupQuery();
  }

  @Test
  void findsUserByEmailAndMapsEmailAsUserId(WireMockRuntimeInfo wm) {
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq '" + EMAIL + "'"))
        .withHeader("Authorization", equalTo("Bearer test-token"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u-1\",\"mail\":\"" + EMAIL
            + "\",\"userPrincipalName\":\"gokhan@tenant\",\"givenName\":\"Gokhan\","
            + "\"surname\":\"Demir\",\"displayName\":\"Gokhan Demir\"}]}")));

    EntraUserQuery query = userQuery();
    query.userId(EMAIL);
    List<User> users =
        userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));

    assertEquals(1, users.size());
    assertEquals(EMAIL, users.get(0).getId());
    assertEquals("Gokhan", users.get(0).getFirstName());
    assertEquals("Demir", users.get(0).getLastName());
    assertEquals(EMAIL, users.get(0).getEmail());
  }

  @Test
  void fallsBackToUpnWhenMailIsEmpty() {
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq 'guest@external'"))
        .willReturn(okJson("{\"value\":[]}")));
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("userPrincipalName eq 'guest@external'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u-2\",\"mail\":null,"
            + "\"userPrincipalName\":\"guest@external\",\"displayName\":\"Guest\"}]}")));

    EntraUserQuery query = userQuery();
    query.userId("guest@external");
    List<User> users =
        userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));

    assertEquals(1, users.size());
    assertEquals("guest@external", users.get(0).getId());
    assertNull(users.get(0).getEmail());
  }

  @Test
  void resolvesTransitiveGroupsOfUserWithDisplayNameIdsAndSecurityGroupFilter() {
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq '" + EMAIL + "'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u-1\",\"mail\":\"" + EMAIL + "\"}]}")));
    stubFor(get(urlPathEqualTo("/v1.0/users/u-1/transitiveMemberOf/microsoft.graph.group"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"g-1\",\"displayName\":\"camunda-admin\",\"securityEnabled\":true},"
            + "{\"id\":\"g-2\",\"displayName\":\"m365-team\",\"securityEnabled\":false}]}")));

    EntraGroupQuery query = groupQuery();
    query.groupMember(EMAIL);
    List<Group> groups =
        groupService.requestGroupsByUserId(CacheableEntraGroupQuery.of(query));

    assertEquals(1, groups.size());
    assertEquals("camunda-admin", groups.get(0).getId());
    assertEquals("camunda-admin", groups.get(0).getName());
    assertEquals("SYSTEM", groups.get(0).getType());
  }

  @Test
  void followsNextLinkPaging(WireMockRuntimeInfo wm) {
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"g-1\",\"displayName\":\"grp-a\",\"securityEnabled\":true}],"
            + "\"@odata.nextLink\":\"" + wm.getHttpBaseUrl() + "/v1.0/groups-page2\"}")));
    stubFor(get(urlPathEqualTo("/v1.0/groups-page2"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"g-2\",\"displayName\":\"grp-b\",\"securityEnabled\":true}]}")));

    List<Group> groups =
        groupService.requestGroupsWithoutUserId(CacheableEntraGroupQuery.of(groupQuery()));

    assertEquals(2, groups.size());
    assertEquals("grp-a", groups.get(0).getId());
    assertEquals("grp-b", groups.get(1).getId());
  }

  @Test
  void failsDeterministicallyOnDuplicateGroupDisplayNames() {
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .withQueryParam("$filter",
            equalTo("displayName eq 'dup-group' and securityEnabled eq true"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"g-1\",\"displayName\":\"dup-group\",\"securityEnabled\":true},"
            + "{\"id\":\"g-2\",\"displayName\":\"dup-group\",\"securityEnabled\":true}]}")));

    assertThrows(IdentityProviderException.class,
        () -> groupService.getEntraAdminGroupId("dup-group"));
  }

  @Test
  void adminGroupIdStaysDisplayNameInDisplayNameMode() {
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .withQueryParam("$filter",
            equalTo("displayName eq 'camunda-admin' and securityEnabled eq true"))
        .willReturn(okJson("{\"value\":[{\"id\":\"g-1\",\"displayName\":\"camunda-admin\","
            + "\"securityEnabled\":true}]}")));

    assertEquals("camunda-admin", groupService.getEntraAdminGroupId("camunda-admin"));
  }

  @Test
  void retriesOnGraphThrottlingHonoringRetryAfter() {
    stubFor(get(urlPathEqualTo("/v1.0/groups")).inScenario("throttle")
        .whenScenarioStateIs(Scenario.STARTED)
        .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
        .willSetStateTo("recovered"));
    stubFor(get(urlPathEqualTo("/v1.0/groups")).inScenario("throttle")
        .whenScenarioStateIs("recovered")
        .willReturn(okJson("{\"value\":[{\"id\":\"g-1\",\"displayName\":\"grp-a\","
            + "\"securityEnabled\":true}]}")));

    List<Group> groups =
        groupService.requestGroupsWithoutUserId(CacheableEntraGroupQuery.of(groupQuery()));

    assertEquals(1, groups.size());
  }

  @Test
  void checkPasswordIsAlwaysFalseSsoOnly() {
    EntraIdentityProviderSession session = new EntraIdentityProviderSession(configuration,
        restClient, tokenProvider, new PassThroughCache<>(), new PassThroughCache<>());

    assertFalse(session.checkPassword(EMAIL, "any-password"));
    assertFalse(session.checkPassword(null, "any-password"));
    assertFalse(session.checkPassword(EMAIL, null));
  }

  @Test
  void unknownUserYieldsEmptyGroupList() {
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("mail eq 'nobody@nowhere'"))
        .willReturn(okJson("{\"value\":[]}")));
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter", equalTo("userPrincipalName eq 'nobody@nowhere'"))
        .willReturn(okJson("{\"value\":[]}")));

    EntraGroupQuery query = groupQuery();
    query.groupMember("nobody@nowhere");
    assertTrue(groupService.requestGroupsByUserId(CacheableEntraGroupQuery.of(query)).isEmpty());
  }
}
