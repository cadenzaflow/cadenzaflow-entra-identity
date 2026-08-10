package org.cadenzaflow.bpm.extension.entra.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.cadenzaflow.bpm.engine.impl.identity.IdentityProviderException;
import org.cadenzaflow.bpm.extension.entra.EntraConfiguration;
import org.cadenzaflow.bpm.extension.entra.metrics.EntraIdentityMetrics;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;

/**
 * Manages client-credentials access tokens for the Microsoft Graph API.
 */
public class GraphTokenProvider {

  private static final EntraPluginLogger LOG = EntraPluginLogger.INSTANCE;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  protected final EntraConfiguration configuration;
  protected final GraphRestClient restClient;

  protected final AtomicReference<GraphTokenContext> context = new AtomicReference<>();

  public GraphTokenProvider(EntraConfiguration configuration, GraphRestClient restClient) {
    this.configuration = configuration;
    this.restClient = restClient;
    restClient.registerTokenProvider(this);
  }

  /**
   * Requests a new access token from the Entra ID token endpoint.
   *
   * @return new context holding the access token
   */
  private GraphTokenContext requestToken() {
    EntraIdentityMetrics.instance().tokenRequested();
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
    HttpEntity<String> request = new HttpEntity<>(
        "client_id=" + urlEncode(configuration.getClientId())
            + "&client_secret=" + urlEncode(configuration.getClientSecret())
            + "&scope=" + urlEncode(configuration.getGraphScope())
            + "&grant_type=client_credentials",
        headers);

    String tokenUrl = configuration.getAuthorityHost() + "/" + configuration.getTenantId()
        + "/oauth2/v2.0/token";
    try {
      ResponseEntity<String> response = restClient.postForEntity(tokenUrl, request, String.class);
      if (!response.getStatusCode().equals(HttpStatus.OK)) {
        throw new IdentityProviderException("Could not connect to " + tokenUrl
            + ": HTTP status code " + response.getStatusCode().value());
      }
      JsonNode json = MAPPER.readTree(response.getBody());
      String accessToken = json.path("access_token").asText(null);
      String tokenType = json.path("token_type").asText("Bearer");
      long expiresInMillis = json.path("expires_in").asLong(300) * 1000;
      if (accessToken == null) {
        throw new IdentityProviderException(
            "Token endpoint " + tokenUrl + " returned no access_token");
      }
      return new GraphTokenContext(accessToken, tokenType, expiresInMillis);
    } catch (RestClientException rce) {
      LOG.requestTokenFailed(rce);
      throw new IdentityProviderException("Unable to get access token from Entra ID", rce);
    } catch (com.fasterxml.jackson.core.JacksonException je) {
      LOG.requestTokenFailed(je);
      throw new IdentityProviderException("Unable to parse token response from Entra ID", je);
    }
  }

  /**
   * Creates a valid request entity for the Microsoft Graph API.
   *
   * @param eventualConsistency whether the {@code ConsistencyLevel: eventual} header is needed
   * @return request entity with the authorization header set
   */
  public HttpEntity<String> createApiRequestEntity(boolean eventualConsistency) {
    GraphTokenContext current = context.get();
    if (current == null || current.isExpired()) {
      synchronized (this) {
        current = context.get();
        if (current == null || current.isExpired()) {
          current = requestToken();
          context.set(current);
        }
      }
    }
    return current.createHttpRequestEntity(eventualConsistency);
  }

  /**
   * Invalidates the current token, forcing a fresh request on next use.
   */
  public void invalidateToken() {
    context.set(null);
  }

  private static String urlEncode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
