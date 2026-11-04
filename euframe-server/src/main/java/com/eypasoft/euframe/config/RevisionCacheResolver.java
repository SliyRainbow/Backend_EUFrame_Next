package com.eypasoft.euframe.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.CacheOperationInvocationContext;
import org.springframework.cache.interceptor.CacheResolver;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;

/** Captures a committed DB revision once per cache operation, including its delayed cache write. */
@Component("revisionCacheResolver")
public class RevisionCacheResolver implements CacheResolver {
    private final ObjectProvider<CacheManager> managers;
    private final NamedParameterJdbcTemplate jdbc;

    public RevisionCacheResolver(ObjectProvider<CacheManager> managers, NamedParameterJdbcTemplate jdbc) {
        this.managers = managers;
        this.jdbc = jdbc;
    }

    @Override
    public Collection<? extends Cache> resolveCaches(CacheOperationInvocationContext<?> context) {
        var names = context.getOperation().getCacheNames();
        // Uncommitted revisions can roll back and later be reused. Never publish
        // transaction-local data under such a namespace.
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            return names.stream().map(org.springframework.cache.support.NoOpCache::new).toList();
        }
        var revisions = jdbc.query("SELECT cache_name, revision FROM system.cache_revision WHERE cache_name IN (:names)",
                Map.of("names", names), result -> {
                    var values = new java.util.HashMap<String, Long>();
                    while (result.next()) values.put(result.getString(1), result.getLong(2));
                    return values;
                });
        CacheManager manager = managers.getObject();
        var caches = new ArrayList<Cache>();
        for (String name : names) {
            Long revision = revisions.get(name);
            if (revision == null) throw new IllegalStateException("Missing authoritative cache revision: " + name);
            caches.add(new RevisionCache(Objects.requireNonNull(manager.getCache(name)), revision));
        }
        return caches;
    }

    private record RevisionCache(Cache delegate, long revision) implements Cache {
        private Object key(Object key) { return "r" + revision + ":" + key; }
        @Override public String getName() { return delegate.getName(); }
        @Override public Object getNativeCache() { return delegate.getNativeCache(); }
        @Override public ValueWrapper get(Object key) { return delegate.get(key(key)); }
        @Override public <T> T get(Object key, Class<T> type) { return delegate.get(key(key), type); }
        @Override public <T> T get(Object key, Callable<T> loader) { return delegate.get(key(key), loader); }
        @Override public void put(Object key, Object value) { delegate.put(key(key), value); }
        @Override public ValueWrapper putIfAbsent(Object key, Object value) { return delegate.putIfAbsent(key(key), value); }
        @Override public void evict(Object key) { delegate.evict(key(key)); }
        @Override public boolean evictIfPresent(Object key) { return delegate.evictIfPresent(key(key)); }
        // A mutation has already advanced the namespace in its transaction. Old
        // generations expire naturally; no Redis SCAN/delete is needed for correctness.
        @Override public void clear() { }
        @Override public boolean invalidate() { return false; }
    }
}
