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
import java.util.List;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.identity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;

/**
 * M2 coverage: enumeration queries (Graph pre-filters), members-of-group listing,
 * group-by-id in both mapping modes, and client-side post processing (exact 'like'
 * semantics, sorting, paging).
 */
@WireMockTest
class EnumerationAndPostProcessTests {

  private EntraConfiguration configuration;
  private GraphUserService userService;
  private GraphGroupService groupService;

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
    userService = new GraphUserService(configuration, restClient, tokenProvider);
    groupService = new GraphGroupService(configuration, restClient, tokenProvider);

    stubFor(post(urlPathEqualTo("/t/oauth2/v2.0/token")).willReturn(okJson(
        "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
  }

  @Test
  void userSearchSendsCombinedGraphPreFilter() {
    stubFor(get(urlPathEqualTo("/v1.0/users"))
        .withQueryParam("$filter",
            equalTo("startswith(mail,'dem') and givenName eq 'Gokhan'"))
        .willReturn(okJson("{\"value\":[{\"id\":\"u1\",\"mail\":\"demo@x\","
            + "\"givenName\":\"Gokhan\"}]}")));

    EntraUserQuery query = new EntraUserQuery();
    query.userEmailLike("dem%");
    query.userFirstName("Gokhan");
    List<User> users = userService.requestUsersWithoutGroupId(CacheableEntraUserQuery.of(query));

    assertEquals(1, users.size());
    assertEquals("demo@x", users.get(0).getId());
  }

  @Test
  void groupMembersListingUsesTransitiveMembersAndSkipsUsersWithoutId() {
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .withQueryParam("$filter",
            equalTo("displayName eq 'grp' and securityEnabled eq true"))
        .willReturn(okJson(
            "{\"value\":[{\"id\":\"g1\",\"displayName\":\"grp\",\"securityEnabled\":true}]}")));
    configuration.setFallbackToUpnWhenMailEmpty(false);
    stubFor(get(urlPathEqualTo("/v1.0/groups/g1/transitiveMembers/microsoft.graph.user"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"u1\",\"mail\":\"a@x\",\"givenName\":\"A\"},"
            + "{\"id\":\"u2\",\"mail\":null,\"userPrincipalName\":\"no-mail@x\"}]}")));

    EntraUserQuery query = new EntraUserQuery();
    query.memberOfGroup("grp");
    List<User> users = userService.requestUsersByGroupId(CacheableEntraUserQuery.of(query));

    // u2 has no mail and fallback is disabled: cannot carry the configured user id
    assertEquals(1, users.size());
    assertEquals("a@x", users.get(0).getId());
  }

  @Test
  void groupByIdUsesDirectLookupInObjectIdMode() {
    configuration.setUseGroupDisplayNameAsCamundaGroupId(false);
    stubFor(get(urlPathEqualTo("/v1.0/groups/g-42"))
        .willReturn(okJson(
            "{\"id\":\"g-42\",\"displayName\":\"grp\",\"securityEnabled\":true}")));

    EntraGroupQuery query = new EntraGroupQuery();
    query.groupId("g-42");
    List<Group> groups = groupService.requestGroupsWithoutUserId(CacheableEntraGroupQuery.of(query));

    assertEquals(1, groups.size());
    assertEquals("g-42", groups.get(0).getId());
    assertEquals("grp", groups.get(0).getName());
  }

  @Test
  void postProcessingEnforcesExactLikeSemanticsSortingAndPaging() {
    User u1 = user("b@x", "Bob", "Zeta");
    User u2 = user("a@x", "Alice", "Alpha");
    User u3 = user("c@y", "Carol", "Midway");

    EntraUserQuery query = new EntraUserQuery();
    query.userEmailLike("%@x");
    query.orderByUserEmail();
    query.asc();

    List<User> result =
        userService.postProcessResults(query, List.of(u1, u2, u3), new StringBuilder());

    // c@y filtered out client-side, remainder sorted by email ascending
    assertEquals(2, result.size());
    assertEquals("a@x", result.get(0).getId());
    assertEquals("b@x", result.get(1).getId());

    // paging: skip 1, max 1
    EntraUserQuery paged = new EntraUserQuery();
    paged.orderByUserEmail();
    paged.asc();
    paged.setFirstResult(1);
    paged.setMaxResults(1);
    List<User> page = userService.postProcessResults(paged, List.of(u1, u2, u3),
        new StringBuilder());
    assertEquals(1, page.size());
    assertEquals("b@x", page.get(0).getId());
  }

  @Test
  void groupPostProcessingSortsByNameDescending() {
    Group g1 = group("alpha");
    Group g2 = group("omega");

    EntraGroupQuery query = new EntraGroupQuery();
    query.orderByGroupName();
    query.desc();

    List<Group> result =
        groupService.postProcessResults(query, List.of(g1, g2), new StringBuilder());

    assertEquals("omega", result.get(0).getName());
    assertEquals("alpha", result.get(1).getName());
  }

  @Test
  void truncatesAtMaxResultSizeWhenMorePagesExist(WireMockRuntimeInfo wm) {
    configuration.setMaxResultSize(1);
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .willReturn(okJson("{\"value\":["
            + "{\"id\":\"g-1\",\"displayName\":\"grp-a\",\"securityEnabled\":true}],"
            + "\"@odata.nextLink\":\"" + wm.getHttpBaseUrl() + "/v1.0/groups-page2\"}")));

    // hard cap honored; ENTRA-01031 warns that the listing is incomplete
    List<Group> groups = groupService.requestGroupsWithoutUserId(
        CacheableEntraGroupQuery.of(new EntraGroupQuery()));

    assertEquals(1, groups.size());
    assertEquals("grp-a", groups.get(0).getId());
  }

  @Test
  void odataLiteralsAreEscaped() {
    stubFor(get(urlPathEqualTo("/v1.0/groups"))
        .withQueryParam("$filter",
            equalTo("displayName eq 'O''Brien''s group' and securityEnabled eq true"))
        .willReturn(okJson("{\"value\":[]}")));

    EntraGroupQuery query = new EntraGroupQuery();
    query.groupName("O'Brien's group");
    assertTrue(groupService.requestGroupsWithoutUserId(CacheableEntraGroupQuery.of(query))
        .isEmpty());
  }

  private static User user(String id, String firstName, String lastName) {
    var u = new org.cadenzaflow.bpm.engine.impl.persistence.entity.UserEntity();
    u.setId(id);
    u.setEmail(id);
    u.setFirstName(firstName);
    u.setLastName(lastName);
    return u;
  }

  private static Group group(String name) {
    var g = new org.cadenzaflow.bpm.engine.impl.persistence.entity.GroupEntity();
    g.setId(name);
    g.setName(name);
    g.setType("WORKFLOW");
    return g;
  }
}
