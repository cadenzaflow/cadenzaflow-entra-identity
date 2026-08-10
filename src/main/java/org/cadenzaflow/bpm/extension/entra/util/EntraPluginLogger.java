package org.cadenzaflow.bpm.extension.entra.util;

import org.cadenzaflow.commons.logging.BaseLogger;

/**
 * Entra ID plugin logger including message IDs.
 */
public class EntraPluginLogger extends BaseLogger {

  public static final String PROJECT_CODE = "ENTRA";

  public static final EntraPluginLogger INSTANCE = BaseLogger.createLogger(
      EntraPluginLogger.class, PROJECT_CODE, "org.cadenzaflow.bpm.extension.entra", "01");

  public void pluginActivated(String pluginClassName, String engineName) {
    logInfo("001", "PLUGIN {} activated on process engine {}", pluginClassName, engineName);
  }

  public void grantGroupPermissions(String administratorGroupName, String administratorGroupId,
      String resourceName) {
    logInfo("002", "GRANT group {}[{}] ALL permissions on resource {}.",
        administratorGroupName, administratorGroupId, resourceName);
  }

  public void grantUserPermissions(String administratorUserName, String resourceName) {
    logInfo("003", "GRANT user {} ALL permissions on resource {}.", administratorUserName,
        resourceName);
  }

  public void missingConfigurationParameter(String parameter) {
    logError("004", "CONFIG parameter {} is mandatory, but hasn't been found", parameter);
  }

  public void activationError(String pluginClassName, String engineName, String errorMessage) {
    logError("005", "PLUGIN {} could not be activated on process engine {}: {}", pluginClassName,
        engineName, errorMessage);
  }

  public void requestTokenFailed(Exception exception) {
    logError("011", "TOKEN request failed: {}", exception.getMessage());
  }

  public void requestFailedUnauthorized(String request) {
    logWarn("013",
        "REQUEST {} failed unauthorized - auto retry once with new token.", request);
  }

  public void requestThrottled(String request, long waitSeconds) {
    logWarn("015", "REQUEST {} throttled by Microsoft Graph (HTTP 429) - retrying in {}s.",
        request, waitSeconds);
  }

  public void passwordLoginUnsupported(String userId) {
    logWarn("016",
        "LOGIN with password rejected for '{}': the Entra ID plugin is SSO-only "
            + "(Entra ROPC is a legacy grant and not supported).", userId);
  }

  public void userNotFound(String userId, Exception exception) {
    logWarn("020", "FIND userId {} failed: {}", userId, exception.getMessage());
  }

  public void userQueryFilter(String filter) {
    logDebug("021", "FIND user with query {}", filter);
  }

  public void groupQueryFilter(String filter) {
    logDebug("022", "FIND group with query {}", filter);
  }

  public void duplicateGroupDisplayName(String displayName) {
    logError("030",
        "GROUP displayName '{}' is not unique in the Entra tenant - group id mapping by display "
            + "name requires unique names. Rename the groups or switch to object-id mapping "
            + "(useGroupDisplayNameAsCamundaGroupId=false).", displayName);
  }

  public void resultTruncated(String request, int maxResults) {
    logWarn("031",
        "QUERY result truncated at max-result-size={} - the directory contains more matching "
            + "entries than were returned. Narrow the query or increase maxResultSize. "
            + "Request: {}", maxResults, request);
  }

  public void groupQueryResult(String summary) {
    // log sensitive data only on debug level
    logDebug("050", summary);
  }

  public void userQueryResult(String summary) {
    // log sensitive data only on debug level
    logDebug("051", summary);
  }
}
