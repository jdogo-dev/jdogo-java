package com.jdogo.context.store;

import com.jdogo.context.core.ContextSnapshot;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryContextStore implements ContextStore {

    // Key: tenantId:contextId -> Map<version, ContextSnapshot>
    private final Map<String, Map<Long, ContextSnapshot>> store = new ConcurrentHashMap<>();
    private final long ttlMillis;

    public InMemoryContextStore() {
        this(-1); // no expiration
    }

    public InMemoryContextStore(long ttlMillis) {
        this.ttlMillis = ttlMillis;
    }

    private String key(String tenantId, String contextId) {
        return (tenantId != null ? tenantId : "default") + ":" + contextId;
    }

    @Override
    public void save(ContextSnapshot snapshot) {
        String k = key(snapshot.getTenantId(), snapshot.getContextId());
        store.computeIfAbsent(k, _k -> new ConcurrentHashMap<>()).put(snapshot.getVersion(), snapshot);
    }

    @Override
    public Optional<ContextSnapshot> load(String tenantId, String contextId) {
        String k = key(tenantId, contextId);
        Map<Long, ContextSnapshot> versions = store.get(k);
        if (versions == null || versions.isEmpty()) return Optional.empty();

        // Get snapshot with highest version
        ContextSnapshot latest = versions.values().stream()
                .max(Comparator.comparingLong(ContextSnapshot::getVersion))
                .orElse(null);

        if (latest != null && ttlMillis > 0) {
            long age = System.currentTimeMillis() - latest.getTimestamp();
            if (age > ttlMillis) {
                delete(tenantId, contextId);
                return Optional.empty();
            }
        }

        return Optional.ofNullable(latest);
    }

    @Override
    public Optional<ContextSnapshot> loadVersion(String tenantId, String contextId, long version) {
        String k = key(tenantId, contextId);
        Map<Long, ContextSnapshot> versions = store.get(k);
        if (versions == null) return Optional.empty();
        return Optional.ofNullable(versions.get(version));
    }

    @Override
    public boolean delete(String tenantId, String contextId) {
        String k = key(tenantId, contextId);
        return store.remove(k) != null;
    }

    @Override
    public List<String> listContexts(String tenantId) {
        String prefix = (tenantId != null ? tenantId : "default") + ":";
        List<String> list = new ArrayList<>();
        for (String k : store.keySet()) {
            if (k.startsWith(prefix)) {
                list.add(k.substring(prefix.length()));
            }
        }
        return list;
    }

    @Override
    public void clear() {
        store.clear();
    }
}
