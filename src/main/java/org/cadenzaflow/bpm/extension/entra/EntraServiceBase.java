package org.cadenzaflow.bpm.extension.entra;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.cadenzaflow.bpm.engine.authorization.Permission;
import org.cadenzaflow.bpm.engine.authorization.Resource;
import org.cadenzaflow.bpm.engine.impl.identity.IdentityProviderException;
import org.cadenzaflow.bpm.engine.impl.context.Context;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;
import org.cadenzaflow.bpm.extension.entra.metrics.EntraIdentityMetrics;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

/**
 * Base class for services implementing user / group queries against Microsoft Graph.
 * Provides OData helpers, paging and id resolution.
 */
public abstract class EntraServiceBase {

  protected static final ObjectMapper MAPPER = new ObjectMapper();

  protected static final String USER_SELECT =
      "$select=id,mail,userPrincipalName,givenName,surname,displayName";
  protected static final String GROUP_SELECT = "$select=id,displayName,securityEnabled";

  protected final EntraConfiguration configuration;
  protected final GraphRestClient restClient;
  protected final GraphTokenProvider tokenProvider;

  protected EntraServiceBase(EntraConfiguration configuration, GraphRestClient restClient,
      GraphTokenProvider tokenProvider) {
    this.configuration = configuration;
    this.restClient = restClient;
    this.tokenProvider = tokenProvider;
  }

  //-------------------------------------------------------------------------
  // Graph access helpers
  //-------------------------------------------------------------------------

  /**
   * Executes a Graph collection request and follows {@code @odata.nextLink} pages until
   * either the collection is exhausted or {@code maxResults} entries were accumulated.
   *
   * @param url the absolute request URL (first page)
   * @param maxResults upper bound of entries to collect
   * @return the accumulated {@code value} entries
   */
  protected List<JsonNode> getAllPages(String url, int maxResults) {
    List<JsonNode> results = new ArrayList<>();
    String next = url;
    boolean truncated = false;
    while (next != null && results.size() < maxResults) {
      JsonNode body = getGraphJson(next);
      for (JsonNode entry : body.path("value")) {
        if (results.size() >= maxResults) {
          truncated = true;
          break;
        }
        results.add(entry);
      }
      JsonNode nextLink = body.get("@odata.nextLink");
      next = nextLink != null ? nextLink.asText() : null;
    }
    if (truncated || next != null) {
      EntraPluginLogger.INSTANCE.resultTruncated(url, maxResults);
      EntraIdentityMetrics.instance().queryTruncated();
    }
    return results;
  }

  /**
   * Executes a Graph request and parses the response body.
   *
   * @param url the absolute request URL
   * @return the parsed JSON body
   */
  protected JsonNode getGraphJson(String url) {
    ResponseEntity<String> response = restClient.getGraph(url, false);
    if (!response.getStatusCode().equals(HttpStatus.OK)) {
      throw new IdentityProviderException("Unable to read from " + configuration.getGraphBaseUrl()
          + ": HTTP status code " + response.getStatusCode().value());
    }
    try {
      return MAPPER.readTree(response.getBody());
    } catch (com.fasterxml.jackson.core.JacksonException je) {
      throw new IdentityProviderException("Unable to parse Microsoft Graph response", je);
    }
  }

  /**
   * Escapes a value for use inside a single-quoted OData filter literal.
   */
  protected static String odataLiteral(String value) {
    return value.replace("'", "''");
  }

  /**
   * URL-encodes a complete OData query expression (blanks, quotes, ...).
   */
  protected static String encodeQuery(String query) {
    return URLEncoder.encode(query, StandardCharsets.UTF_8).replace("+", "%20");
  }

  //-------------------------------------------------------------------------
  // User and group id resolution dependent on configuration settings
  //-------------------------------------------------------------------------

  /**
   * Resolves the Entra object id of a user from the engine user id.
   *
   * @param userId the user id as sent by the client (email / UPN / object id per config)
   * @return the Entra object id
   * @throws EntraUserNotFoundException in case the user cannot be found
   * @throws RestClientException in case of technical errors
   */
  protected String getEntraUserObjectId(String userId)
      throws EntraUserNotFoundException, RestClientException {
    if (!configuration.isUseEmailAsCamundaUserId() && !configuration.isUseUpnAsCamundaUserId()) {
      return userId;
    }
    JsonNode user = findUserNode(userId);
    if (user == null) {
      throw new EntraUserNotFoundException(userId
          + (configuration.isUseEmailAsCamundaUserId()
              ? " not found - email unknown"
              : " not found - userPrincipalName unknown"));
    }
    return user.path("id").asText();
  }

  /**
   * Finds the raw Graph user node for an engine user id, or {@code null} when absent.
   */
  protected JsonNode findUserNode(String userId) throws RestClientException {
    try {
      if (configuration.isUseEmailAsCamundaUserId()) {
        String filter = "mail eq '" + odataLiteral(userId) + "'";
        List<JsonNode> byMail = getAllPages(configuration.getGraphBaseUrl()
            + "/users?" + USER_SELECT + "&$filter=" + encodeQuery(filter), 2);
        if (!byMail.isEmpty()) {
          return byMail.get(0);
        }
        if (configuration.isFallbackToUpnWhenMailEmpty()) {
          return findByUpn(userId);
        }
        return null;
      } else if (configuration.isUseUpnAsCamundaUserId()) {
        return findByUpn(userId);
      } else {
        // object-id mode: direct lookup
        try {
          return getGraphJson(configuration.getGraphBaseUrl() + "/users/"
              + encodeQuery(userId) + "?" + USER_SELECT);
        } catch (HttpClientErrorException.NotFound nf) {
          return null;
        }
      }
    } catch (HttpClientErrorException hcee) {
      if (hcee.getStatusCode().equals(HttpStatus.NOT_FOUND)) {
        return null;
      }
      throw hcee;
    }
  }

  private JsonNode findByUpn(String upn) {
    String filter = "userPrincipalName eq '" + odataLiteral(upn) + "'";
    List<JsonNode> byUpn = getAllPages(configuration.getGraphBaseUrl()
        + "/users?" + USER_SELECT + "&$filter=" + encodeQuery(filter), 2);
    return byUpn.isEmpty() ? null : byUpn.get(0);
  }

  /**
   * Resolves the Entra object id of a group from the engine group id.
   *
   * @param groupId the group id as sent by the client (displayName or object id per config)
   * @return the Entra object id
   * @throws EntraGroupNotFoundException in case the group cannot be found
   * @throws RestClientException in case of technical errors
   */
  protected String getEntraGroupObjectId(String groupId)
      throws EntraGroupNotFoundException, RestClientException {
    if (!configuration.isUseGroupDisplayNameAsCamundaGroupId()) {
      return groupId;
    }
    String filter = "displayName eq '" + odataLiteral(groupId) + "'";
    if (configuration.isSecurityGroupsOnly()) {
      filter += " and securityEnabled eq true";
    }
    List<JsonNode> groups = getAllPages(configuration.getGraphBaseUrl()
        + "/groups?" + GROUP_SELECT + "&$filter=" + encodeQuery(filter), 3);
    if (groups.isEmpty()) {
      throw new EntraGroupNotFoundException(groupId + " not found - displayName unknown");
    }
    if (groups.size() > 1) {
      EntraPluginLogger.INSTANCE.duplicateGroupDisplayName(groupId);
      throw new IdentityProviderException("Group displayName '" + groupId
          + "' is not unique in the Entra tenant - cannot map it to a single group id");
    }
    return groups.get(0).path("id").asText();
  }

  //-------------------------------------------------------------------------
  // General helper methods (client-side post filtering, mirroring the Keycloak plugin)
  //-------------------------------------------------------------------------

  protected int getMaxQueryResultSize() {
    return configuration.getMaxResultSize();
  }

  protected boolean matches(Object queryParameter, Object attribute) {
    return queryParameter == null || queryParameter.equals(attribute);
  }

  protected boolean matches(Object[] queryParameter, Object attribute) {
    return queryParameter == null || queryParameter.length == 0
        || (attribute != null && Arrays.asList(queryParameter).contains(attribute));
  }

  protected boolean matchesLike(String queryParameter, String attribute) {
    if (queryParameter == null) {
      return true;
    } else if (attribute == null) {
      return queryParameter.replaceAll("[%\\*]", "").length() == 0;
    }
    return attribute.matches(queryParameter.replaceAll("[%\\*]", ".*"));
  }

  protected static int compare(final String str1, final String str2) {
    if (str1 == null && str2 == null) {
      return 0;
    }
    if (str1 == null) {
      return -1;
    }
    if (str2 == null) {
      return 1;
    }
    return str1.compareTo(str2);
  }

  protected boolean isAuthenticatedUser(String userId) {
    if (userId == null) {
      return false;
    }
    // null-safe outside an engine command context (e.g. plugin startup, tests)
    var commandContext = Context.getCommandContext();
    return commandContext != null
        && userId.equalsIgnoreCase(commandContext.getAuthenticatedUserId());
  }

  protected boolean isAuthorized(Permission permission, Resource resource, String resourceId) {
    if (!configuration.isAuthorizationCheckEnabled()) {
      return true;
    }
    // outside an engine command context no engine authorization is in effect
    var commandContext = Context.getCommandContext();
    return commandContext == null
        || commandContext.getAuthorizationManager().isAuthorized(permission, resource, resourceId);
  }
}
