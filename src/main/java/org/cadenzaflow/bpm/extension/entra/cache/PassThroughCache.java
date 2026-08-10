package org.cadenzaflow.bpm.extension.entra.cache;

import java.util.function.Function;

/**
 * A no-op {@link QueryCache}: always computes.
 */
public class PassThroughCache<K, V> implements QueryCache<K, V> {

  @Override
  public V getOrCompute(K key, Function<K, V> computation) {
    return computation.apply(key);
  }

  @Override
  public void clear() {
    // nothing to do
  }
}
