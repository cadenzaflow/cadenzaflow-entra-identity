package org.cadenzaflow.bpm.extension.entra;

import java.util.List;
import org.cadenzaflow.bpm.engine.identity.Group;
import org.cadenzaflow.bpm.engine.identity.User;
import org.cadenzaflow.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.cadenzaflow.bpm.engine.impl.interceptor.Session;
import org.cadenzaflow.bpm.engine.impl.interceptor.SessionFactory;
import org.cadenzaflow.bpm.extension.entra.cache.CacheConfiguration;
import org.cadenzaflow.bpm.extension.entra.cache.CacheFactory;
import org.cadenzaflow.bpm.extension.entra.cache.QueryCache;
import org.cadenzaflow.bpm.extension.entra.graph.GraphRestClient;
import org.cadenzaflow.bpm.extension.entra.graph.GraphTokenProvider;
import org.springframework.http.client.ClientHttpRequestInterceptor;

/**
 * Entra ID identity provider session factory.
 */
public class EntraIdentityProviderFactory implements SessionFactory {

  protected final EntraConfiguration configuration;
  protected final GraphTokenProvider tokenProvider;
  protected final GraphRestClient restClient;

  protected QueryCache<CacheableEntraUserQuery, List<User>> userQueryCache;
  protected QueryCache<CacheableEntraGroupQuery, List<Group>> groupQueryCache;

  /**
   * Creates a new Entra ID session factory.
   *
   * @param configuration the plugin configuration
   * @param customHttpRequestInterceptors custom interceptors to modify the behavior of the
   *     default {@link GraphRestClient}
   */
  public EntraIdentityProviderFactory(EntraConfiguration configuration,
      List<ClientHttpRequestInterceptor> customHttpRequestInterceptors) {
    this.configuration = configuration;

    CacheConfiguration cacheConfiguration = CacheConfiguration.from(configuration);
    this.userQueryCache = CacheFactory.create(cacheConfiguration);
    this.groupQueryCache = CacheFactory.create(cacheConfiguration);

    this.restClient = GraphRestClient.createPooled(configuration);
    restClient.getInterceptors().addAll(customHttpRequestInterceptors);

    this.tokenProvider = new GraphTokenProvider(configuration, restClient);
  }

  @Override
  public Class<?> getSessionType() {
    return ReadOnlyIdentityProvider.class;
  }

  @Override
  public Session openSession() {
    return new EntraIdentityProviderSession(configuration, restClient, tokenProvider,
        userQueryCache, groupQueryCache);
  }

  /**
   * Immediately clears all cached query results.
   */
  public void clearCache() {
    userQueryCache.clear();
    groupQueryCache.clear();
  }
}
