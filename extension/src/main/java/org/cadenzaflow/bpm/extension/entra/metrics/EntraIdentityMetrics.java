package org.cadenzaflow.bpm.extension.entra.metrics;

/**
 * The {@code cadenzaflow.identity.*} meter family. Micrometer is an <em>optional</em>
 * dependency: when it is absent from the classpath every operation is a no-op, so the
 * plugin stays usable outside Spring Boot / Micrometer environments.
 *
 * <p>Meters (registered against {@code Metrics.globalRegistry}, which Spring Boot binds
 * its autoconfigured registry to by default):
 * <ul>
 *   <li>{@code cadenzaflow.identity.graph.requests} — timer, tag {@code outcome}
 *       ({@code success|client-error|server-error|io-error})</li>
 *   <li>{@code cadenzaflow.identity.graph.throttled} — counter (HTTP 429 responses)</li>
 *   <li>{@code cadenzaflow.identity.graph.unauthorized.retries} — counter (401 retry-once)</li>
 *   <li>{@code cadenzaflow.identity.token.requests} — counter (client-credentials calls)</li>
 *   <li>{@code cadenzaflow.identity.query.truncations} — counter (paired with ENTRA-01031)</li>
 *   <li>{@code cadenzaflow.identity.cache} — counter, tags {@code cache=user|group},
 *       {@code result=hit|miss}</li>
 * </ul>
 */
public interface EntraIdentityMetrics {

  void recordGraphRequest(long durationNanos, String outcome);

  void graphThrottled();

  void unauthorizedRetry();

  void tokenRequested();

  void queryTruncated();

  void cacheAccess(String cache, boolean hit);

  /** No-op fallback when Micrometer is not on the classpath. */
  EntraIdentityMetrics NOOP = new EntraIdentityMetrics() {
    @Override
    public void recordGraphRequest(long durationNanos, String outcome) {
      // no-op
    }

    @Override
    public void graphThrottled() {
      // no-op
    }

    @Override
    public void unauthorizedRetry() {
      // no-op
    }

    @Override
    public void tokenRequested() {
      // no-op
    }

    @Override
    public void queryTruncated() {
      // no-op
    }

    @Override
    public void cacheAccess(String cache, boolean hit) {
      // no-op
    }
  };

  /**
   * The active recorder: Micrometer-backed when {@code micrometer-core} is present,
   * otherwise the no-op.
   */
  static EntraIdentityMetrics instance() {
    return Holder.INSTANCE;
  }

  final class Holder {
    static final EntraIdentityMetrics INSTANCE = create();

    private Holder() {
    }

    private static EntraIdentityMetrics create() {
      try {
        Class.forName("io.micrometer.core.instrument.Metrics");
        return new MicrometerIdentityMetrics();
      } catch (ClassNotFoundException | LinkageError e) {
        return NOOP;
      }
    }
  }
}
