package org.cadenzaflow.bpm.extension.entra.graph;

import java.net.URI;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.cadenzaflow.bpm.extension.entra.EntraConfiguration;
import org.cadenzaflow.bpm.extension.entra.metrics.EntraIdentityMetrics;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.cadenzaflow.bpm.extension.entra.util.EntraPluginLogger;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

/**
 * Graph-specific {@link RestTemplate} taking care of authentication, a single retry in case
 * of HTTP 401, and bounded retries honoring {@code Retry-After} on HTTP 429 throttling.
 *
 * <p>This is the httpclient4 port of the primary artifact's class, for the -java11 line.
 * Only the transport wiring in {@link #createPooled} differs: Spring 5.3's
 * {@code HttpComponentsClientHttpRequestFactory} takes an {@code org.apache.http} client,
 * while Spring 6+ takes an {@code org.apache.hc.client5} one. Everything below that is
 * identical to the shared source, which is why the shared file is excluded from this
 * module rather than duplicated wholesale.
 */
public class GraphRestClient extends RestTemplate {

  private static final EntraPluginLogger LOG = EntraPluginLogger.INSTANCE;

  /**
   * Creates a client backed by a pooled Apache HttpClient sized from the configuration.
   * Transport wiring stays inside the graph package.
   */
  public static GraphRestClient createPooled(EntraConfiguration configuration) {
    GraphRestClient client = new GraphRestClient();
    PoolingHttpClientConnectionManager connectionManager =
        new PoolingHttpClientConnectionManager();
    connectionManager.setMaxTotal(configuration.getMaxHttpConnections());
    client.setRequestFactory(new HttpComponentsClientHttpRequestFactory(
        HttpClientBuilder.create()
            .setConnectionManager(connectionManager)
            .build()));
    client.setConfiguration(configuration);
    return client;
  }

  private GraphTokenProvider tokenProvider;
  private EntraConfiguration configuration;

  /**
   * Executes a GET request against the Graph API using the default request entity
   * (authorization header included).
   *
   * @param url the absolute URL
   * @param eventualConsistency whether the {@code ConsistencyLevel: eventual} header is needed
   * @return the response body
   * @throws RestClientException in case of any errors
   */
  public ResponseEntity<String> getGraph(String url, boolean eventualConsistency)
      throws RestClientException {
    return exchangeWithRetries(url, eventualConsistency, 0);
  }

  private ResponseEntity<String> exchangeWithRetries(String url, boolean eventualConsistency,
      int attempt) throws RestClientException {
    try {
      return timedExchange(url, eventualConsistency);
    } catch (HttpClientErrorException.Unauthorized u) {
      // retry once in case of HTTP 401 (e.g. token revoked server-side)
      LOG.requestFailedUnauthorized(url);
      EntraIdentityMetrics.instance().unauthorizedRetry();
      tokenProvider.invalidateToken();
      return timedExchange(url, eventualConsistency);
    } catch (HttpClientErrorException.TooManyRequests t) {
      EntraIdentityMetrics.instance().graphThrottled();
      if (attempt >= configuration.getMaxThrottlingRetries()) {
        throw t;
      }
      long waitSeconds = retryAfterSeconds(t);
      LOG.requestThrottled(url, waitSeconds);
      try {
        Thread.sleep(waitSeconds * 1000);
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        throw t;
      }
      return exchangeWithRetries(url, eventualConsistency, attempt + 1);
    }
  }

  private ResponseEntity<String> timedExchange(String url, boolean eventualConsistency) {
    long start = System.nanoTime();
    String outcome = "success";
    try {
      // URI.create: the URL is already fully encoded by the services; prevents double expansion
      return super.exchange(URI.create(url), HttpMethod.GET,
          tokenProvider.createApiRequestEntity(eventualConsistency), String.class);
    } catch (HttpClientErrorException e) {
      outcome = "client-error";
      throw e;
    } catch (HttpServerErrorException e) {
      outcome = "server-error";
      throw e;
    } catch (RestClientException e) {
      outcome = "io-error";
      throw e;
    } finally {
      EntraIdentityMetrics.instance().recordGraphRequest(System.nanoTime() - start, outcome);
    }
  }

  private long retryAfterSeconds(HttpClientErrorException.TooManyRequests t) {
    long waitSeconds = 2;
    String retryAfter = t.getResponseHeaders() != null
        ? t.getResponseHeaders().getFirst("Retry-After")
        : null;
    if (retryAfter != null) {
      try {
        waitSeconds = Long.parseLong(retryAfter.trim());
      } catch (NumberFormatException ignored) {
        // keep default
      }
    }
    return Math.max(1, Math.min(waitSeconds, configuration.getMaxThrottlingWaitSeconds()));
  }

  /**
   * Registers the token provider (called by {@link GraphTokenProvider}).
   *
   * @param tokenProvider the token provider
   */
  public void registerTokenProvider(GraphTokenProvider tokenProvider) {
    this.tokenProvider = tokenProvider;
  }

  /**
   * @param configuration the plugin configuration (throttling settings)
   */
  public void setConfiguration(EntraConfiguration configuration) {
    this.configuration = configuration;
  }

  /**
   * Token endpoint POST used by the {@link GraphTokenProvider}; bypasses the bearer logic.
   */
  @Override
  public <T> ResponseEntity<T> postForEntity(String url, Object request, Class<T> responseType,
      Object... uriVariables) throws RestClientException {
    return super.postForEntity(url, request, responseType, uriVariables);
  }
}
