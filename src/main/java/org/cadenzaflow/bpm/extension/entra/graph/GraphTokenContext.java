package org.cadenzaflow.bpm.extension.entra.graph;

import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * Holds a Microsoft Graph access token acquired via the client-credentials grant.
 *
 * <p>Unlike Keycloak's client-credentials flow there is no refresh token: a new token is
 * simply requested again shortly before expiry.</p>
 */
public class GraphTokenContext {

  private static final long EXPIRY_SKEW_MILLIS = 60_000L;

  private final HttpHeaders headers;
  private final long expiresAt;

  public GraphTokenContext(String accessToken, String tokenType, long expiresInMillis) {
    headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.add(HttpHeaders.AUTHORIZATION, tokenType + " " + accessToken);
    expiresAt = System.currentTimeMillis() + expiresInMillis - EXPIRY_SKEW_MILLIS;
  }

  /**
   * Creates a new HTTP request entity including the authorization header.
   *
   * @param eventualConsistency whether to add the {@code ConsistencyLevel: eventual} header
   *     required by Graph advanced queries ({@code $search}, {@code $count}, ...)
   * @return the request entity
   */
  public HttpEntity<String> createHttpRequestEntity(boolean eventualConsistency) {
    if (!eventualConsistency) {
      return new HttpEntity<>(headers);
    }
    HttpHeaders advanced = new HttpHeaders();
    advanced.addAll(headers);
    advanced.add("ConsistencyLevel", "eventual");
    return new HttpEntity<>(advanced);
  }

  /**
   * @return {@code true} in case a new token must be requested
   */
  public boolean isExpired() {
    return System.currentTimeMillis() >= expiresAt;
  }
}
