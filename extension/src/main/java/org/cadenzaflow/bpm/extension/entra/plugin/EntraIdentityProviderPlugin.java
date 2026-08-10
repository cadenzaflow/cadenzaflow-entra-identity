package org.cadenzaflow.bpm.extension.entra.plugin;

import static org.cadenzaflow.bpm.engine.authorization.Authorization.ANY;
import static org.cadenzaflow.bpm.engine.authorization.Authorization.AUTH_TYPE_GRANT;
import static org.cadenzaflow.bpm.engine.authorization.Permissions.ALL;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.cadenzaflow.bpm.engine.AuthorizationService;
import org.cadenzaflow.bpm.engine.ProcessEngine;
import org.cadenzaflow.bpm.engine.authorization.Resource;
import org.cadenzaflow.bpm.engine.authorization.Resources;
import org.cadenzaflow.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cadenzaflow.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.cadenzaflow.bpm.engine.impl.persistence.entity.AuthorizationEntity;
import org.cadenzaflow.bpm.extension.entra.EntraConfiguration;
import org.cadenzaflow.bpm.extension.entra.EntraIdentityProviderFactory;
import org.cadenzaflow.bpm.extension.entra.EntraIdentityProviderSession;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.util.StringUtils;

/**
 * {@link ProcessEnginePlugin} providing Entra ID (Azure AD) identity provider support
 * backed by the Microsoft Graph API.
 *
 * <p>This class extends {@link EntraConfiguration} such that the configuration properties
 * can be set directly on this class via the <code>&lt;properties .../&gt;</code> element in
 * bpm-platform.xml / processes.xml or via Spring configuration properties.</p>
 */
public class EntraIdentityProviderPlugin extends EntraConfiguration implements
    ProcessEnginePlugin {

  private static final EntraPluginLogger LOG = EntraPluginLogger.INSTANCE;

  private boolean authorizationEnabled;

  private EntraIdentityProviderFactory identityProviderFactory = null;

  /** Custom interceptors to modify the behavior of the default Graph REST client. */
  private List<ClientHttpRequestInterceptor> customHttpRequestInterceptors =
      Collections.emptyList();

  @Override
  public void preInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
    checkMandatoryConfigurationParameters(processEngineConfiguration);

    authorizationEnabled = processEngineConfiguration.isAuthorizationEnabled();

    if (StringUtils.hasLength(administratorGroupName)
        && processEngineConfiguration.getAdminGroups() == null) {
      processEngineConfiguration.setAdminGroups(new ArrayList<>());
    }
    if (StringUtils.hasLength(administratorUserId)
        && processEngineConfiguration.getAdminUsers() == null) {
      processEngineConfiguration.setAdminUsers(new ArrayList<>());
    }

    identityProviderFactory =
        new EntraIdentityProviderFactory(this, customHttpRequestInterceptors);
    processEngineConfiguration.setIdentityProviderSessionFactory(identityProviderFactory);

    LOG.pluginActivated(getClass().getSimpleName(),
        processEngineConfiguration.getProcessEngineName());
  }

  @Override
  public void postInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
    // nothing to do
  }

  @Override
  public void postProcessEngineBuild(ProcessEngine processEngine) {
    String administratorGroupId = null;
    if (StringUtils.hasLength(administratorGroupName)) {
      // resolve the engine group id (also validates existence and displayName uniqueness)
      administratorGroupId = ((EntraIdentityProviderSession) identityProviderFactory.openSession())
          .getEntraAdminGroupId(administratorGroupName);
      ((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration())
          .getAdminGroups().add(administratorGroupId);
    }

    if (StringUtils.hasLength(administratorUserId)) {
      administratorUserId = ((EntraIdentityProviderSession) identityProviderFactory.openSession())
          .getEntraAdminUserId(administratorUserId);
      ((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration())
          .getAdminUsers().add(administratorUserId);
    }

    // administrator authorizations are only required when authorization is enabled
    if (!authorizationEnabled) {
      return;
    }

    final AuthorizationService authorizationService = processEngine.getAuthorizationService();

    if (StringUtils.hasLength(administratorGroupName)) {
      for (Resource resource : Resources.values()) {
        if (authorizationService.createAuthorizationQuery().groupIdIn(administratorGroupId)
            .resourceType(resource).resourceId(ANY).count() == 0) {
          AuthorizationEntity adminGroupAuth = new AuthorizationEntity(AUTH_TYPE_GRANT);
          adminGroupAuth.setGroupId(administratorGroupId);
          adminGroupAuth.setResource(resource);
          adminGroupAuth.setResourceId(ANY);
          adminGroupAuth.addPermission(ALL);
          authorizationService.saveAuthorization(adminGroupAuth);
          LOG.grantGroupPermissions(administratorGroupName, administratorGroupId,
              resource.resourceName());
        }
      }
    }

    if (StringUtils.hasLength(administratorUserId)) {
      for (Resource resource : Resources.values()) {
        if (authorizationService.createAuthorizationQuery().userIdIn(administratorUserId)
            .resourceType(resource).resourceId(ANY).count() == 0) {
          AuthorizationEntity adminUserAuth = new AuthorizationEntity(AUTH_TYPE_GRANT);
          adminUserAuth.setUserId(administratorUserId);
          adminUserAuth.setResource(resource);
          adminUserAuth.setResourceId(ANY);
          adminUserAuth.addPermission(ALL);
          authorizationService.saveAuthorization(adminUserAuth);
          LOG.grantUserPermissions(administratorUserId, resource.resourceName());
        }
      }
    }
  }

  private void checkMandatoryConfigurationParameters(
      ProcessEngineConfigurationImpl processEngineConfiguration) {
    List<String> missing = new ArrayList<>();
    if (!StringUtils.hasLength(tenantId)) {
      LOG.missingConfigurationParameter("tenantId");
      missing.add("tenantId");
    }
    if (!StringUtils.hasLength(clientId)) {
      LOG.missingConfigurationParameter("clientId");
      missing.add("clientId");
    }
    if (!StringUtils.hasLength(clientSecret)) {
      LOG.missingConfigurationParameter("clientSecret");
      missing.add("clientSecret");
    }
    if (!missing.isEmpty()) {
      String message = "Unable to initialize plugin " + getClass().getSimpleName()
          + ": missing mandatory configuration parameters: " + missing;
      LOG.activationError(getClass().getSimpleName(),
          processEngineConfiguration.getProcessEngineName(), message);
      throw new IllegalStateException(message);
    }
    if (isUseEmailAsCamundaUserId() && isUseUpnAsCamundaUserId()) {
      String message = "Unable to initialize plugin " + getClass().getSimpleName()
          + ": cannot use configuration parameters 'useEmailAsCamundaUserId' AND "
          + "'useUpnAsCamundaUserId' at the same time";
      LOG.activationError(getClass().getSimpleName(),
          processEngineConfiguration.getProcessEngineName(), message);
      throw new IllegalStateException(message);
    }
  }

  /**
   * Immediately clears all cached query results.
   */
  public void clearCache() {
    identityProviderFactory.clearCache();
  }

  /**
   * @param customHttpRequestInterceptors the custom http request interceptors
   */
  public void setCustomHttpRequestInterceptors(
      List<ClientHttpRequestInterceptor> customHttpRequestInterceptors) {
    this.customHttpRequestInterceptors = customHttpRequestInterceptors;
  }
}
