package org.cadenzaflow.bpm.extension.entra;

import java.util.List;
import org.cadenzaflow.bpm.engine.BadUserRequestException;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.identity.GroupQuery;
import org.cadenzaflow.bpm.engine.identity.NativeUserQuery;
import org.cadenzaflow.bpm.engine.identity.Tenant;
import org.cadenzaflow.bpm.engine.identity.TenantQuery;
import org.cadenzaflow.bpm.engine.identity.User;
import org.cadenzaflow.bpm.engine.identity.UserQuery;
import org.cadenzaflow.bpm.engine.impl.UserQueryImpl;
import org.cadenzaflow.bpm.engine.impl.context.Context;
import org.cadenzaflow.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.cadenzaflow.bpm.engine.impl.interceptor.CommandContext;
import org.cadenzaflow.bpm.extension.entra.cache.QueryCache;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;
import org.cadenzaflow.bpm.extension.entra.metrics.EntraIdentityMetrics;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.util.StringUtils;

/**
 * Entra ID {@link ReadOnlyIdentityProvider} backed by the Microsoft Graph API.
 */
public class EntraIdentityProviderSession implements ReadOnlyIdentityProvider {

  protected final EntraConfiguration configuration;

  protected final GraphUserService userService;
  protected final GraphGroupService groupService;

  protected final QueryCache<CacheableEntraUserQuery, List<User>> userQueryCache;
  protected final QueryCache<CacheableEntraGroupQuery, List<Group>> groupQueryCache;

  public EntraIdentityProviderSession(EntraConfiguration configuration,
      GraphRestClient restClient, GraphTokenProvider tokenProvider,
      QueryCache<CacheableEntraUserQuery, List<User>> userQueryCache,
      QueryCache<CacheableEntraGroupQuery, List<Group>> groupQueryCache) {
    this.configuration = configuration;
    this.userService = new GraphUserService(configuration, restClient, tokenProvider);
    this.groupService = new GraphGroupService(configuration, restClient, tokenProvider);
    this.userQueryCache = userQueryCache;
    this.groupQueryCache = groupQueryCache;
  }

  @Override
  public void flush() {
    // nothing to do
  }

  @Override
  public void close() {
    // nothing to do
  }

  //-------------------------------------------------------------------------
  // Users
  //-------------------------------------------------------------------------

  @Override
  public User findUserById(String userId) {
    return createUserQuery(Context.getCommandContext())
        .userId(userId).singleResult();
  }

  @Override
  public UserQuery createUserQuery() {
    return new EntraUserQuery(
        Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
  }

  @Override
  public UserQueryImpl createUserQuery(CommandContext commandContext) {
    return new EntraUserQuery();
  }

  @Override
  public NativeUserQuery createNativeUserQuery() {
    throw new BadUserRequestException(
        "Native user queries are not supported for the Entra ID identity provider.");
  }

  protected long findUserCountByQueryCriteria(EntraUserQuery userQuery) {
    return findUserByQueryCriteria(userQuery).size();
  }

  protected List<User> findUserByQueryCriteria(EntraUserQuery userQuery) {
    StringBuilder resultLogger = new StringBuilder();
    if (EntraPluginLogger.INSTANCE.isDebugEnabled()) {
      resultLogger.append("Entra user query results: [");
    }

    boolean[] miss = {false};
    List<User> allMatchingUsers = userQueryCache
        .getOrCompute(CacheableEntraUserQuery.of(userQuery), query -> {
          miss[0] = true;
          return doFindUserByQueryCriteria(query);
        });
    EntraIdentityMetrics.instance().cacheAccess("user", !miss[0]);

    List<User> processedUsers = userService.postProcessResults(userQuery, allMatchingUsers,
        resultLogger);

    if (EntraPluginLogger.INSTANCE.isDebugEnabled()) {
      resultLogger.append("]");
      EntraPluginLogger.INSTANCE.userQueryResult(resultLogger.toString());
    }
    return processedUsers;
  }

  private List<User> doFindUserByQueryCriteria(CacheableEntraUserQuery userQuery) {
    if (StringUtils.hasLength(userQuery.getGroupId())) {
      return userService.requestUsersByGroupId(userQuery);
    }
    return userService.requestUsersWithoutGroupId(userQuery);
  }

  /**
   * Resolves the engine user id of the configured admin user.
   */
  public String getEntraAdminUserId(String configuredAdminUserId) {
    return userService.getEntraAdminUserId(configuredAdminUserId);
  }

  //-------------------------------------------------------------------------
  // Login / password check: SSO-only by design
  //-------------------------------------------------------------------------

  /**
   * {@inheritDoc}
   *
   * <p>Always {@code false}: Entra ID's resource-owner-password grant (ROPC) is a legacy
   * flow rejected for MFA / conditional-access / federated accounts, so the plugin is
   * SSO-only. Users authenticate through the OIDC login of the embedding application.</p>
   */
  @Override
  public boolean checkPassword(String userId, String password) {
    if (StringUtils.hasLength(userId)) {
      EntraPluginLogger.INSTANCE.passwordLoginUnsupported(userId);
    }
    return false;
  }

  //-------------------------------------------------------------------------
  // Groups
  //-------------------------------------------------------------------------

  @Override
  public Group findGroupById(String groupId) {
    return createGroupQuery(Context.getCommandContext())
        .groupId(groupId).singleResult();
  }

  @Override
  public GroupQuery createGroupQuery() {
    return new EntraGroupQuery(
        Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
  }

  @Override
  public GroupQuery createGroupQuery(CommandContext commandContext) {
    return new EntraGroupQuery();
  }

  protected long findGroupCountByQueryCriteria(EntraGroupQuery groupQuery) {
    return findGroupByQueryCriteria(groupQuery).size();
  }

  protected List<Group> findGroupByQueryCriteria(EntraGroupQuery groupQuery) {
    StringBuilder resultLogger = new StringBuilder();
    if (EntraPluginLogger.INSTANCE.isDebugEnabled()) {
      resultLogger.append("Entra group query results: [");
    }

    boolean[] miss = {false};
    List<Group> allMatchingGroups = groupQueryCache
        .getOrCompute(CacheableEntraGroupQuery.of(groupQuery), query -> {
          miss[0] = true;
          return doFindGroupByQueryCriteria(query);
        });
    EntraIdentityMetrics.instance().cacheAccess("group", !miss[0]);

    List<Group> processedGroups = groupService.postProcessResults(groupQuery, allMatchingGroups,
        resultLogger);

    if (EntraPluginLogger.INSTANCE.isDebugEnabled()) {
      resultLogger.append("]");
      EntraPluginLogger.INSTANCE.groupQueryResult(resultLogger.toString());
    }
    return processedGroups;
  }

  private List<Group> doFindGroupByQueryCriteria(CacheableEntraGroupQuery groupQuery) {
    if (StringUtils.hasLength(groupQuery.getUserId())) {
      return groupService.requestGroupsByUserId(groupQuery);
    }
    return groupService.requestGroupsWithoutUserId(groupQuery);
  }

  /**
   * Resolves the engine group id of the configured admin group.
   */
  public String getEntraAdminGroupId(String configuredAdminGroupName) {
    return groupService.getEntraAdminGroupId(configuredAdminGroupName);
  }

  //-------------------------------------------------------------------------
  // Tenants
  //-------------------------------------------------------------------------

  @Override
  public TenantQuery createTenantQuery() {
    return new EntraTenantQuery(
        Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
  }

  @Override
  public TenantQuery createTenantQuery(CommandContext commandContext) {
    return new EntraTenantQuery();
  }

  @Override
  public Tenant findTenantById(String id) {
    // multi-tenancy is not supported for the Entra ID plugin
    return null;
  }
}
