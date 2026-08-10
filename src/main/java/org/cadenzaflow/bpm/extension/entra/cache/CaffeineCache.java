package org.cadenzaflow.bpm.extension.entra.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * An implementation of {@link QueryCache} backed by Caffeine.
 */
public class CaffeineCache<K, V> implements QueryCache<K, V> {

  private final Cache<K, V> cache;

  public CaffeineCache(CacheConfiguration config) {
    this(config, Ticker.systemTicker());
  }

  public CaffeineCache(CacheConfiguration config, Ticker ticker) {
    this.cache = Caffeine.newBuilder()
        .ticker(ticker)
        .maximumSize(config.getMaxSize())
        .expireAfterWrite(config.getExpirationTimeout())
        .build();
  }

  @Override
  public V getOrCompute(K key, Function<K, V> computation) {
    return this.cache.get(key, computation);
  }

  @Override
  public void clear() {
    this.cache.invalidateAll();
  }

  /**
   * Triggers pending eviction tasks; useful in tests since Caffeine evicts asynchronously.
   */
  public void cleanUp() {
    this.cache.cleanUp();
  }

  /**
   * Returns cached entries as a map; useful for asserting entries in tests.
   */
  public ConcurrentMap<K, V> asMap() {
    return this.cache.asMap();
  }
}
