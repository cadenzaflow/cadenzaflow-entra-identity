package org.cadenzaflow.bpm.extension.entra.cache;

import java.time.Duration;
import org.cadenzaflow.bpm.extension.entra.EntraConfiguration;

/**
 * Query cache configuration as parsed from {@link EntraConfiguration}.
 */
public class CacheConfiguration {

  private final boolean enabled;
  private final int maxSize;
  private final Duration expirationTimeout;

  private CacheConfiguration(boolean enabled, int maxSize, Duration expirationTimeout) {
    this.enabled = enabled;
    this.maxSize = maxSize;
    this.expirationTimeout = expirationTimeout;
  }

  /**
   * Creates a new query cache configuration out of the overall plugin configuration.
   *
   * @param configuration the Entra identity provider configuration
   * @return the resulting query cache configuration
   */
  public static CacheConfiguration from(EntraConfiguration configuration) {
    return new CacheConfiguration(configuration.isCacheEnabled(), configuration.getMaxCacheSize(),
        Duration.ofMinutes(configuration.getCacheExpirationTimeoutMin()));
  }

  public boolean isEnabled() {
    return enabled;
  }

  public int getMaxSize() {
    return maxSize;
  }

  public Duration getExpirationTimeout() {
    return expirationTimeout;
  }
}
