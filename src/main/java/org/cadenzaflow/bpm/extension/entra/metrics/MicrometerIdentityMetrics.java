package org.cadenzaflow.bpm.extension.entra.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;

/**
 * Micrometer-backed implementation of {@link EntraIdentityMetrics}, registering against
 * {@link Metrics#globalRegistry} (Spring Boot binds its autoconfigured registry there by
 * default, so the meters surface on /actuator/prometheus without any wiring).
 */
class MicrometerIdentityMetrics implements EntraIdentityMetrics {

  private static final String PREFIX = "cadenzaflow.identity.";

  private final Counter throttled = Counter.builder(PREFIX + "graph.throttled")
      .description("Microsoft Graph requests answered with HTTP 429")
      .register(Metrics.globalRegistry);

  private final Counter unauthorizedRetries =
      Counter.builder(PREFIX + "graph.unauthorized.retries")
          .description("Graph requests retried once after HTTP 401 with a fresh token")
          .register(Metrics.globalRegistry);

  private final Counter tokenRequests = Counter.builder(PREFIX + "token.requests")
      .description("Client-credentials token requests towards Entra ID")
      .register(Metrics.globalRegistry);

  private final Counter truncations = Counter.builder(PREFIX + "query.truncations")
      .description("Directory queries truncated at max-result-size (see ENTRA-01031)")
      .register(Metrics.globalRegistry);

  @Override
  public void recordGraphRequest(long durationNanos, String outcome) {
    Timer.builder(PREFIX + "graph.requests")
        .description("Microsoft Graph request duration")
        .tag("outcome", outcome)
        .register(Metrics.globalRegistry)
        .record(Duration.ofNanos(durationNanos));
  }

  @Override
  public void graphThrottled() {
    throttled.increment();
  }

  @Override
  public void unauthorizedRetry() {
    unauthorizedRetries.increment();
  }

  @Override
  public void tokenRequested() {
    tokenRequests.increment();
  }

  @Override
  public void queryTruncated() {
    truncations.increment();
  }

  @Override
  public void cacheAccess(String cache, boolean hit) {
    Counter.builder(PREFIX + "cache")
        .description("Identity query cache accesses")
        .tag("cache", cache)
        .tag("result", hit ? "hit" : "miss")
        .register(Metrics.globalRegistry)
        .increment();
  }
}
