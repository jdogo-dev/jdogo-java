package com.jdogo.context.store.redis;

import com.jdogo.context.core.ContextSnapshot;
import com.jdogo.context.store.ContextStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Redis-backed distributed implementation of ContextStore supporting
 * multi-tenant isolation, automatic TTL expiration, and version-indexed snapshots.
 */
public class RedisContextStore implements ContextStore {

    private static final Logger log = LoggerFactory.getLogger(RedisContextStore.class);

    private final String keyPrefix;
    private final long ttlSeconds;
    private final RedisClientAdapter client;

    public RedisContextStore() {
        this("jdogo:context:", 3600, null);
    }

    public RedisContextStore(String keyPrefix, long ttlSeconds) {
        this(keyPrefix, ttlSeconds, null);
    }

    public RedisContextStore(String keyPrefix, long ttlSeconds, RedisClientAdapter client) {
        this.keyPrefix = keyPrefix != null ? keyPrefix : "jdogo:context:";
        this.ttlSeconds = ttlSeconds;
        this.client = client != null ? client : new InMemoryRedisAdapter();
    }

    public static RedisContextStore create() {
        return new RedisContextStore();
    }

    public static RedisContextStore create(long ttlSeconds) {
        return new RedisContextStore("jdogo:context:", ttlSeconds);
    }

    public static RedisContextStore create(RedisClientAdapter client, long ttlSeconds) {
        return new RedisContextStore("jdogo:context:", ttlSeconds, client);
    }

    /**
     * Attempts to connect to a live Redis server via TCP socket; falls back gracefully to in-memory mode if unreachable.
     */
    public static RedisContextStore connectOrFallback(String host, int port, long ttlSeconds) {
        if (SocketRedisAdapter.isAvailable(host, port, 1000)) {
            log.info("Connected successfully to Redis server at {}:{}", host, port);
            return new RedisContextStore("jdogo:context:", ttlSeconds, new SocketRedisAdapter(host, port));
        } else {
            log.warn("Redis server not reachable at {}:{}. Falling back to an in-memory store: snapshots are not shared "
                    + "between processes and are lost on restart.", host, port);
            return new RedisContextStore("jdogo:context:", ttlSeconds, new InMemoryRedisAdapter());
        }
    }

    @Override
    public void save(ContextSnapshot snapshot) {
        String tenant = snapshot.getTenantId();
        String contextId = snapshot.getContextId();
        long version = snapshot.getVersion();

        String latestKey = buildKey(tenant, contextId, "latest");
        String versionKey = buildKey(tenant, contextId, "v" + version);
        String indexKey = buildTenantIndexKey(tenant);
        String versionsKey = buildKey(tenant, contextId, "versions");

        String wire = snapshot.toWireFormat();

        // Store latest snapshot
        client.set(latestKey, wire);
        // Store version-pinned snapshot
        client.set(versionKey, wire);
        // Add to tenant context index set
        client.sadd(indexKey, contextId);
        // Remember the version key so delete() can remove it
        client.sadd(versionsKey, versionKey);

        if (ttlSeconds > 0) {
            client.expire(latestKey, ttlSeconds);
            client.expire(versionKey, ttlSeconds);
            client.expire(versionsKey, ttlSeconds);
            client.expire(indexKey, ttlSeconds);
        }

        log.debug("Saved snapshot {} (v{}) for tenant {}", contextId, version, tenant);
    }

    @Override
    public Optional<ContextSnapshot> load(String tenantId, String contextId) {
        String latestKey = buildKey(tenantId, contextId, "latest");
        String wire = client.get(latestKey);
        if (wire == null || wire.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(ContextSnapshot.fromWireFormat(wire));
        } catch (Exception e) {
            log.error("Failed to parse snapshot wire format for key {}", latestKey, e);
            return Optional.empty();
        }
    }

    @Override
    public Optional<ContextSnapshot> loadVersion(String tenantId, String contextId, long version) {
        String versionKey = buildKey(tenantId, contextId, "v" + version);
        String wire = client.get(versionKey);
        if (wire == null || wire.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(ContextSnapshot.fromWireFormat(wire));
        } catch (Exception e) {
            log.error("Failed to parse versioned snapshot wire format for key {}", versionKey, e);
            return Optional.empty();
        }
    }

    @Override
    public boolean delete(String tenantId, String contextId) {
        String latestKey = buildKey(tenantId, contextId, "latest");
        String indexKey = buildTenantIndexKey(tenantId);

        String versionsKey = buildKey(tenantId, contextId, "versions");

        client.srem(indexKey, contextId);
        for (String versionKey : client.smembers(versionsKey)) {
            client.del(versionKey);
        }
        client.del(versionsKey);
        return client.del(latestKey) > 0;
    }

    @Override
    public List<String> listContexts(String tenantId) {
        String indexKey = buildTenantIndexKey(tenantId);
        Set<String> members = client.smembers(indexKey);
        if (members == null || members.isEmpty()) return Collections.emptyList();
        return new ArrayList<>(members);
    }

    @Override
    /**
     * Deletes every key under this store's prefix. Other data in the same Redis database is left alone.
     */
    public void clear() {
        client.deleteByPrefix(keyPrefix);
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    private void validateContextId(String contextId) {
        if (contextId == null || contextId.isBlank()) {
            throw new IllegalArgumentException("contextId must not be null or blank");
        }
        if (contextId.contains(":") || contextId.contains("\r") || contextId.contains("\n") || contextId.contains("\0")) {
            throw new IllegalArgumentException("contextId contains prohibited control characters or delimiters: " + contextId);
        }
    }

    private String sanitizeIdentifier(String paramName, String value) {
        if (value == null || value.isBlank()) {
            return "default";
        }
        if (value.contains(":") || value.contains("\r") || value.contains("\n") || value.contains("\0")) {
            throw new IllegalArgumentException(paramName + " contains prohibited control characters or delimiters: " + value);
        }
        return value;
    }

    private String buildKey(String tenantId, String contextId, String suffix) {
        validateContextId(contextId);
        String safeTenant = sanitizeIdentifier("tenantId", tenantId);
        return keyPrefix + safeTenant + ":" + contextId + ":" + suffix;
    }

    private String buildTenantIndexKey(String tenantId) {
        String safeTenant = sanitizeIdentifier("tenantId", tenantId);
        return keyPrefix + safeTenant + ":__index__";
    }

    /**
     * Interface abstracting raw Redis operations so that Jedis, Lettuce, or mock clients
     * can be plugged in seamlessly.
     */
    public interface RedisClientAdapter {
        void set(String key, String value);
        String get(String key);
        long del(String key);
        void expire(String key, long seconds);
        void sadd(String key, String member);
        void srem(String key, String member);
        Set<String> smembers(String key);
        void flushAll();

        /**
         * Deletes every key that starts with {@code prefix}. Used by {@link RedisContextStore#clear()},
         * which must never flush keys that belong to other applications.
         */
        default void deleteByPrefix(String prefix) {
            throw new UnsupportedOperationException(
                    getClass().getName() + " must implement deleteByPrefix for RedisContextStore.clear()");
        }
    }

    /**
     * Default high-speed concurrent in-memory Redis simulator for standalone or testing setups.
     */
    public static class InMemoryRedisAdapter implements RedisClientAdapter {
        private final Map<String, String> strings = new ConcurrentHashMap<>();
        private final Map<String, Set<String>> sets = new ConcurrentHashMap<>();

        @Override
        public void set(String key, String value) {
            strings.put(key, value);
        }

        @Override
        public String get(String key) {
            return strings.get(key);
        }

        @Override
        public long del(String key) {
            String removed = strings.remove(key);
            return removed != null ? 1 : 0;
        }

        @Override
        public void expire(String key, long seconds) {
            // TTL simulated in-memory
        }

        @Override
        public void sadd(String key, String member) {
            sets.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(member);
        }

        @Override
        public void srem(String key, String member) {
            Set<String> set = sets.get(key);
            if (set != null) set.remove(member);
        }

        @Override
        public Set<String> smembers(String key) {
            Set<String> set = sets.get(key);
            return set != null ? new HashSet<>(set) : Collections.emptySet();
        }

        @Override
        public void flushAll() {
            strings.clear();
            sets.clear();
        }

        @Override
        public void deleteByPrefix(String prefix) {
            strings.keySet().removeIf(k -> k.startsWith(prefix));
            sets.keySet().removeIf(k -> k.startsWith(prefix));
        }
    }
}
