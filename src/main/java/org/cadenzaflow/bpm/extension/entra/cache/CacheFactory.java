package org.cadenzaflow.bpm.extension.entra.cache;

/**
 * Creates the {@link QueryCache} implementation matching the configuration.
 */
public final class CacheFactory {

  private CacheFactory() {
  }

  public static <K, V> QueryCache<K, V> create(CacheConfiguration configuration) {
    if (configuration.isEnabled()) {
      return new CaffeineCache<>(configuration);
    }
    return new PassThroughCache<>();
  }
}
