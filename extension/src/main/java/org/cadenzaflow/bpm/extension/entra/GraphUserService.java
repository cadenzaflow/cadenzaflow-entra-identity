package org.cadenzaflow.bpm.extension.entra;

import static org.cadenzaflow.bpm.engine.authorization.Permissions.READ;
import static org.cadenzaflow.bpm.engine.authorization.Resources.USER;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.cadenzaflow.bpm.engine.identity.User;
import org.cadenzaflow.bpm.engine.impl.Direction;
import org.cadenzaflow.bpm.engine.impl.QueryOrderingProperty;
import org.cadenzaflow.bpm.engine.impl.UserQueryProperty;
import org.cadenzaflow.bpm.engine.impl.identity.IdentityProviderException;
import org.cadenzaflow.bpm.engine.impl.persistence.entity.UserEntity;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

/**
 * Implementation of user queries against the Microsoft Graph API.
 */
public class GraphUserService extends EntraServiceBase {

  public GraphUserService(EntraConfiguration configuration, GraphRestClient restClient,
      GraphTokenProvider tokenProvider) {
    super(configuration, restClient, tokenProvider);
  }

  /**
   * Gets the engine user id of the configured admin user, resolving it consistently with
   * the user id mapping flags.
   *
   * @param configuredAdminUserId the originally configured admin user id
   * @return the engine user id of the admin user
   */
  public String getEntraAdminUserId(String configuredAdminUserId) {
    try {
      JsonNode user = findUserNode(configuredAdminUserId);
      if (user == null) {
        throw new IdentityProviderException(
            "Configured administratorUserId " + configuredAdminUserId + " does not exist.");
      }
      return userIdOf(user);
    } catch (RestClientException rce) {
      throw new IdentityProviderException(
          "Unable to read data of configured administratorUserId " + configuredAdminUserId, rce);
    }
  }

  /**
   * Requests users of a specific group.
   *
   * @param query the user query - including a groupId criterion
   * @return list of matching users
   */
  public List<User> requestUsersByGroupId(CacheableEntraUserQuery query) {
    String groupId = query.getGroupId();
    try {
      String objectId;
      try {
        objectId = getEntraGroupObjectId(groupId);
      } catch (EntraGroupNotFoundException e) {
        return Collections.emptyList();
      }

      String membersSegment = configuration.isTransitiveGroupMembership()
          ? "/transitiveMembers/microsoft.graph.user"
          : "/members/microsoft.graph.user";
      List<JsonNode> members = getAllPages(configuration.getGraphBaseUrl() + "/groups/"
          + objectId + membersSegment + "?" + USER_SELECT + "&$top=" + pageSize(),
          getMaxQueryResultSize());
      return transformUsers(members);
    } catch (HttpClientErrorException.NotFound nf) {
      return Collections.emptyList();
    } catch (RestClientException rce) {
      throw new IdentityProviderException("Unable to query members of group " + groupId, rce);
    }
  }

  /**
   * Requests users.
   *
   * @param query the user query - not including a groupId criterion
   * @return list of matching users
   */
  public List<User> requestUsersWithoutGroupId(CacheableEntraUserQuery query) {
    try {
      if (StringUtils.hasLength(query.getId())) {
        return userByIdAsList(query.getId());
      }
      if (query.getIds() != null && query.getIds().length == 1) {
        return userByIdAsList(query.getIds()[0]);
      }

      String filter = createUserSearchFilter(query);
      String url = configuration.getGraphBaseUrl() + "/users?" + USER_SELECT
          + "&$top=" + pageSize()
          + (filter.isEmpty() ? "" : "&$filter=" + encodeQuery(filter));
      EntraPluginLogger.INSTANCE.userQueryFilter(filter);
      return transformUsers(getAllPages(url, getMaxQueryResultSize()));
    } catch (RestClientException rce) {
      throw new IdentityProviderException("Unable to query users", rce);
    }
  }

  private List<User> userByIdAsList(String userId) {
    JsonNode user = findUserNode(userId);
    if (user == null) {
      return Collections.emptyList();
    }
    return transformUsers(List.of(user));
  }

  /**
   * Post processes a Graph query result: client-side filtering, sorting and paging.
   *
   * @param query the original query
   * @param userList the full result list returned from Graph
   * @param resultLogger the log accumulator
   * @return the filtered, sorted and paginated list of users
   */
  public List<User> postProcessResults(EntraUserQuery query, List<User> userList,
      StringBuilder resultLogger) {
    Stream<User> processed = userList.stream().filter(user -> isValid(query, user, resultLogger));

    if (!query.getOrderingProperties().isEmpty()) {
      processed = processed.sorted(new UserComparator(query.getOrderingProperties()));
    }

    if ((query.getFirstResult() > 0) || (query.getMaxResults() < Integer.MAX_VALUE)) {
      processed = processed.skip(query.getFirstResult()).limit(query.getMaxResults());
    }

    return processed.collect(Collectors.toList());
  }

  private boolean isValid(EntraUserQuery query, User user, StringBuilder resultLogger) {
    // Graph filters are used as pre-filters only; enforce exact query semantics client-side
    if (!matches(query.getId(), user.getId())) {
      return false;
    }
    if (!matches(query.getIds(), user.getId())) {
      return false;
    }
    if (!matches(query.getEmail(), user.getEmail())) {
      return false;
    }
    if (!matchesLike(query.getEmailLike(), user.getEmail())) {
      return false;
    }
    if (!matches(query.getFirstName(), user.getFirstName())) {
      return false;
    }
    if (!matchesLike(query.getFirstNameLike(), user.getFirstName())) {
      return false;
    }
    if (!matches(query.getLastName(), user.getLastName())) {
      return false;
    }
    if (!matchesLike(query.getLastNameLike(), user.getLastName())) {
      return false;
    }

    if (isAuthenticatedUser(user.getId()) || isAuthorized(READ, USER, user.getId())) {
      if (EntraPluginLogger.INSTANCE.isDebugEnabled()) {
        resultLogger.append(user);
        resultLogger.append(", ");
      }
      return true;
    }
    return false;
  }

  /**
   * Creates a Graph {@code $filter} expression for the query's pre-filterable criteria.
   */
  private String createUserSearchFilter(CacheableEntraUserQuery query) {
    List<String> clauses = new ArrayList<>();
    if (StringUtils.hasLength(query.getEmail())) {
      clauses.add("mail eq '" + odataLiteral(query.getEmail()) + "'");
    }
    if (StringUtils.hasLength(query.getEmailLike())) {
      clauses.add("startswith(mail,'" + odataLiteral(stripWildcards(query.getEmailLike())) + "')");
    }
    if (StringUtils.hasLength(query.getFirstName())) {
      clauses.add("givenName eq '" + odataLiteral(query.getFirstName()) + "'");
    }
    if (StringUtils.hasLength(query.getFirstNameLike())) {
      clauses.add("startswith(givenName,'"
          + odataLiteral(stripWildcards(query.getFirstNameLike())) + "')");
    }
    if (StringUtils.hasLength(query.getLastName())) {
      clauses.add("surname eq '" + odataLiteral(query.getLastName()) + "'");
    }
    if (StringUtils.hasLength(query.getLastNameLike())) {
      clauses.add("startswith(surname,'"
          + odataLiteral(stripWildcards(query.getLastNameLike())) + "')");
    }
    return String.join(" and ", clauses);
  }

  private static String stripWildcards(String value) {
    // leading wildcards cannot be pre-filtered on Graph; the remainder acts as pre-filter
    // and exact 'like' semantics are enforced client-side in isValid()
    String stripped = value.replaceAll("[%\\*]", "");
    return stripped;
  }

  private List<User> transformUsers(List<JsonNode> nodes) {
    List<User> users = new ArrayList<>();
    for (JsonNode node : nodes) {
      UserEntity user = transformUser(node);
      if (user != null) {
        users.add(user);
      }
    }
    return users;
  }

  /**
   * Maps a Graph user node to a {@link UserEntity}, or {@code null} when the node cannot
   * provide the configured user id (e.g. no mail in email mode without UPN fallback).
   */
  private UserEntity transformUser(JsonNode node) {
    String id = userIdOf(node);
    if (!StringUtils.hasLength(id)) {
      return null;
    }
    UserEntity user = new UserEntity();
    user.setId(id);
    user.setFirstName(textOrNull(node, "givenName"));
    user.setLastName(textOrNull(node, "surname"));
    if (!StringUtils.hasLength(user.getFirstName()) && !StringUtils.hasLength(user.getLastName())) {
      user.setFirstName(textOrNull(node, "displayName"));
    }
    user.setEmail(textOrNull(node, "mail"));
    return user;
  }

  private String userIdOf(JsonNode node) {
    if (configuration.isUseEmailAsCamundaUserId()) {
      String mail = textOrNull(node, "mail");
      if (StringUtils.hasLength(mail)) {
        return mail;
      }
      return configuration.isFallbackToUpnWhenMailEmpty()
          ? textOrNull(node, "userPrincipalName")
          : null;
    }
    if (configuration.isUseUpnAsCamundaUserId()) {
      return textOrNull(node, "userPrincipalName");
    }
    return textOrNull(node, "id");
  }

  private static String textOrNull(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  private int pageSize() {
    return Math.min(getMaxQueryResultSize(), 999);
  }

  /**
   * Helper for client-side user ordering.
   */
  private static class UserComparator implements Comparator<User> {
    private static final int USER_ID = 0;
    private static final int EMAIL = 1;
    private static final int FIRST_NAME = 2;
    private static final int LAST_NAME = 3;

    private final int[] order;
    private final boolean[] desc;

    UserComparator(List<QueryOrderingProperty> orderList) {
      this.order = new int[orderList.size()];
      this.desc = new boolean[orderList.size()];
      for (int i = 0; i < orderList.size(); i++) {
        QueryOrderingProperty qop = orderList.get(i);
        if (qop.getQueryProperty().equals(UserQueryProperty.USER_ID)) {
          order[i] = USER_ID;
        } else if (qop.getQueryProperty().equals(UserQueryProperty.EMAIL)) {
          order[i] = EMAIL;
        } else if (qop.getQueryProperty().equals(UserQueryProperty.FIRST_NAME)) {
          order[i] = FIRST_NAME;
        } else if (qop.getQueryProperty().equals(UserQueryProperty.LAST_NAME)) {
          order[i] = LAST_NAME;
        } else {
          order[i] = -1;
        }
        desc[i] = Direction.DESCENDING.equals(qop.getDirection());
      }
    }

    @Override
    public int compare(User u1, User u2) {
      int c = 0;
      for (int i = 0; i < order.length; i++) {
        // classic switch, not the arrow form: these sources are also compiled
        // at release 11 for the -java11 artifact, and arrow switches need 14+
        switch (order[i]) {
          case USER_ID:
            c = EntraServiceBase.compare(u1.getId(), u2.getId());
            break;
          case EMAIL:
            c = EntraServiceBase.compare(u1.getEmail(), u2.getEmail());
            break;
          case FIRST_NAME:
            c = EntraServiceBase.compare(u1.getFirstName(), u2.getFirstName());
            break;
          case LAST_NAME:
            c = EntraServiceBase.compare(u1.getLastName(), u2.getLastName());
            break;
          default:
            // do nothing
            break;
        }
        if (c != 0) {
          return desc[i] ? -c : c;
        }
      }
      return c;
    }
  }
}
