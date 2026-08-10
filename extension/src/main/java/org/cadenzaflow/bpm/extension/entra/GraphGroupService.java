package org.cadenzaflow.bpm.extension.entra;

import static org.cadenzaflow.bpm.engine.authorization.Permissions.READ;
import static org.cadenzaflow.bpm.engine.authorization.Resources.GROUP;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.impl.Direction;
import org.cadenzaflow.bpm.engine.impl.GroupQueryProperty;
import org.cadenzaflow.bpm.engine.impl.QueryOrderingProperty;
import org.cadenzaflow.bpm.engine.impl.identity.IdentityProviderException;
import org.cadenzaflow.bpm.engine.impl.persistence.entity.GroupEntity;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

/**
 * Implementation of group queries against the Microsoft Graph API.
 */
public class GraphGroupService extends EntraServiceBase {

  private static final String GROUP_TYPE_SYSTEM = "SYSTEM";
  private static final String GROUP_TYPE_WORKFLOW = "WORKFLOW";

  public GraphGroupService(EntraConfiguration configuration, GraphRestClient restClient,
      GraphTokenProvider tokenProvider) {
    super(configuration, restClient, tokenProvider);
  }

  /**
   * Gets the engine group id of the configured admin group, resolving it consistently with
   * the group id mapping flag. Also validates displayName uniqueness at startup.
   *
   * @param configuredAdminGroupName the originally configured admin group name
   * @return the engine group id of the admin group
   */
  public String getEntraAdminGroupId(String configuredAdminGroupName) {
    try {
      // resolve to prove existence and uniqueness (throws otherwise)
      String objectId = getEntraGroupObjectId(configuredAdminGroupName);
      return configuration.isUseGroupDisplayNameAsCamundaGroupId()
          ? configuredAdminGroupName
          : objectId;
    } catch (EntraGroupNotFoundException e) {
      throw new IdentityProviderException(
          "Configured administratorGroupName " + configuredAdminGroupName + " does not exist.", e);
    } catch (RestClientException rce) {
      throw new IdentityProviderException(
          "Unable to read data of configured administratorGroupName " + configuredAdminGroupName,
          rce);
    }
  }

  /**
   * Requests the groups of a specific user.
   *
   * @param query the group query - including a userId criterion
   * @return list of matching groups
   */
  public List<Group> requestGroupsByUserId(CacheableEntraGroupQuery query) {
    String userId = query.getUserId();
    try {
      String objectId;
      try {
        objectId = getEntraUserObjectId(userId);
      } catch (EntraUserNotFoundException e) {
        EntraPluginLogger.INSTANCE.userNotFound(userId, e);
        return Collections.emptyList();
      }

      String memberOfSegment = configuration.isTransitiveGroupMembership()
          ? "/transitiveMemberOf/microsoft.graph.group"
          : "/memberOf/microsoft.graph.group";
      List<JsonNode> groups = getAllPages(configuration.getGraphBaseUrl() + "/users/"
          + objectId + memberOfSegment + "?" + GROUP_SELECT + "&$top=" + pageSize(),
          getMaxQueryResultSize());
      return transformGroups(groups);
    } catch (HttpClientErrorException.NotFound nf) {
      return Collections.emptyList();
    } catch (RestClientException rce) {
      throw new IdentityProviderException("Unable to query groups of user " + userId, rce);
    }
  }

  /**
   * Requests groups.
   *
   * @param query the group query - not including a userId criterion
   * @return list of matching groups
   */
  public List<Group> requestGroupsWithoutUserId(CacheableEntraGroupQuery query) {
    try {
      if (StringUtils.hasLength(query.getId())) {
        return groupByIdAsList(query.getId());
      }
      if (query.getIds() != null && query.getIds().length == 1) {
        return groupByIdAsList(query.getIds()[0]);
      }

      String filter = createGroupSearchFilter(query);
      String url = configuration.getGraphBaseUrl() + "/groups?" + GROUP_SELECT
          + "&$top=" + pageSize()
          + (filter.isEmpty() ? "" : "&$filter=" + encodeQuery(filter));
      EntraPluginLogger.INSTANCE.groupQueryFilter(filter);
      return transformGroups(getAllPages(url, getMaxQueryResultSize()));
    } catch (RestClientException rce) {
      throw new IdentityProviderException("Unable to query groups", rce);
    }
  }

  private List<Group> groupByIdAsList(String groupId) {
    try {
      if (configuration.isUseGroupDisplayNameAsCamundaGroupId()) {
        String objectId = getEntraGroupObjectId(groupId);
        JsonNode group = getGraphJson(configuration.getGraphBaseUrl() + "/groups/" + objectId
            + "?" + GROUP_SELECT);
        return transformGroups(List.of(group));
      }
      JsonNode group = getGraphJson(configuration.getGraphBaseUrl() + "/groups/"
          + encodeQuery(groupId) + "?" + GROUP_SELECT);
      return transformGroups(List.of(group));
    } catch (EntraGroupNotFoundException e) {
      return Collections.emptyList();
    } catch (HttpClientErrorException.NotFound nf) {
      return Collections.emptyList();
    }
  }

  /**
   * Post processes a Graph query result: client-side filtering, sorting and paging.
   *
   * @param query the original query
   * @param groupList the full result list returned from Graph
   * @param resultLogger the log accumulator
   * @return the filtered, sorted and paginated list of groups
   */
  public List<Group> postProcessResults(EntraGroupQuery query, List<Group> groupList,
      StringBuilder resultLogger) {
    Stream<Group> processed =
        groupList.stream().filter(group -> isValid(query, group, resultLogger));

    if (!query.getOrderingProperties().isEmpty()) {
      processed = processed.sorted(new GroupComparator(query.getOrderingProperties()));
    }

    if ((query.getFirstResult() > 0) || (query.getMaxResults() < Integer.MAX_VALUE)) {
      processed = processed.skip(query.getFirstResult()).limit(query.getMaxResults());
    }

    return processed.collect(Collectors.toList());
  }

  private boolean isValid(EntraGroupQuery query, Group group, StringBuilder resultLogger) {
    if (!matches(query.getId(), group.getId())) {
      return false;
    }
    if (!matches(query.getIds(), group.getId())) {
      return false;
    }
    if (!matches(query.getName(), group.getName())) {
      return false;
    }
    if (!matchesLike(query.getNameLike(), group.getName())) {
      return false;
    }
    if (!matches(query.getType(), group.getType())) {
      return false;
    }

    if (isAuthorized(READ, GROUP, group.getId())) {
      if (EntraPluginLogger.INSTANCE.isDebugEnabled()) {
        resultLogger.append(group);
        resultLogger.append(", ");
      }
      return true;
    }
    return false;
  }

  private String createGroupSearchFilter(CacheableEntraGroupQuery query) {
    List<String> clauses = new ArrayList<>();
    if (StringUtils.hasLength(query.getName())) {
      clauses.add("displayName eq '" + odataLiteral(query.getName()) + "'");
    }
    if (StringUtils.hasLength(query.getNameLike())) {
      clauses.add("startswith(displayName,'"
          + odataLiteral(query.getNameLike().replaceAll("[%\\*]", "")) + "')");
    }
    if (configuration.isSecurityGroupsOnly()) {
      clauses.add("securityEnabled eq true");
    }
    return String.join(" and ", clauses);
  }

  private List<Group> transformGroups(List<JsonNode> nodes) {
    List<Group> groups = new ArrayList<>();
    for (JsonNode node : nodes) {
      if (configuration.isSecurityGroupsOnly() && !node.path("securityEnabled").asBoolean(false)) {
        continue;
      }
      GroupEntity group = transformGroup(node);
      if (group != null) {
        groups.add(group);
      }
    }
    return groups;
  }

  private GroupEntity transformGroup(JsonNode node) {
    String displayName = textOrNull(node, "displayName");
    String objectId = textOrNull(node, "id");
    String id = configuration.isUseGroupDisplayNameAsCamundaGroupId() ? displayName : objectId;
    if (!StringUtils.hasLength(id)) {
      return null;
    }
    GroupEntity group = new GroupEntity();
    group.setId(id);
    group.setName(displayName);
    group.setType(id.equals(configuration.getAdministratorGroupName())
        ? GROUP_TYPE_SYSTEM
        : GROUP_TYPE_WORKFLOW);
    return group;
  }

  private static String textOrNull(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  private int pageSize() {
    return Math.min(getMaxQueryResultSize(), 999);
  }

  /**
   * Helper for client-side group ordering.
   */
  private static class GroupComparator implements Comparator<Group> {
    private static final int GROUP_ID = 0;
    private static final int NAME = 1;
    private static final int TYPE = 2;

    private final int[] order;
    private final boolean[] desc;

    GroupComparator(List<QueryOrderingProperty> orderList) {
      this.order = new int[orderList.size()];
      this.desc = new boolean[orderList.size()];
      for (int i = 0; i < orderList.size(); i++) {
        QueryOrderingProperty qop = orderList.get(i);
        if (qop.getQueryProperty().equals(GroupQueryProperty.GROUP_ID)) {
          order[i] = GROUP_ID;
        } else if (qop.getQueryProperty().equals(GroupQueryProperty.NAME)) {
          order[i] = NAME;
        } else if (qop.getQueryProperty().equals(GroupQueryProperty.TYPE)) {
          order[i] = TYPE;
        } else {
          order[i] = -1;
        }
        desc[i] = Direction.DESCENDING.equals(qop.getDirection());
      }
    }

    @Override
    public int compare(Group g1, Group g2) {
      int c = 0;
      for (int i = 0; i < order.length; i++) {
        // classic switch, not the arrow form: these sources are also compiled
        // at release 11 for the -java11 artifact, and arrow switches need 14+
        switch (order[i]) {
          case GROUP_ID:
            c = EntraServiceBase.compare(g1.getId(), g2.getId());
            break;
          case NAME:
            c = EntraServiceBase.compare(g1.getName(), g2.getName());
            break;
          case TYPE:
            c = EntraServiceBase.compare(g1.getType(), g2.getType());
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
