package com.jdogo.context.store.redis;

import com.jdogo.context.core.ContextSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class RedisContextStoreTest {

    private RedisContextStore store;

    @BeforeEach
    void setUp() {
        store = new RedisContextStore("test:jdogo:", 300);
        store.clear();
    }

    @Test
    @DisplayName("Saves and loads latest snapshot from Redis store")
    void testSaveAndLoadLatest() {
        ContextSnapshot snapshot = new ContextSnapshot(
                "agent-session-1",
                "tenant-alpha",
                1L,
                System.currentTimeMillis(),
                Map.of("user_id", "u-100", "role", "ADMIN")
        );

        store.save(snapshot);

        Optional<ContextSnapshot> loadedOpt = store.load("tenant-alpha", "agent-session-1");
        assertThat(loadedOpt).isPresent();
        ContextSnapshot loaded = loadedOpt.get();

        assertThat(loaded.getContextId()).isEqualTo("agent-session-1");
        assertThat(loaded.getTenantId()).isEqualTo("tenant-alpha");
        assertThat(loaded.getVersion()).isEqualTo(1L);
        assertThat(loaded.getState().get("user_id")).isEqualTo("u-100");
        assertThat(loaded.getState().get("role")).isEqualTo("ADMIN");
        assertThat(loaded.getStateHash()).isEqualTo(snapshot.getStateHash());
    }

    @Test
    @DisplayName("Supports version-pinned historical snapshot loading")
    void testLoadHistoricalVersion() {
        long now = System.currentTimeMillis();
        ContextSnapshot v1 = new ContextSnapshot("ctx-2", "tenant-beta", 1L, now, Map.of("step", "init"));
        ContextSnapshot v2 = new ContextSnapshot("ctx-2", "tenant-beta", 2L, now + 100, Map.of("step", "processing"));
        ContextSnapshot v3 = new ContextSnapshot("ctx-2", "tenant-beta", 3L, now + 200, Map.of("step", "done"));

        store.save(v1);
        store.save(v2);
        store.save(v3);

        // Load latest
        Optional<ContextSnapshot> latest = store.load("tenant-beta", "ctx-2");
        assertThat(latest).isPresent();
        assertThat(latest.get().getVersion()).isEqualTo(3L);
        assertThat(latest.get().getState().get("step")).isEqualTo("done");

        // Load v1
        Optional<ContextSnapshot> hist1 = store.loadVersion("tenant-beta", "ctx-2", 1L);
        assertThat(hist1).isPresent();
        assertThat(hist1.get().getVersion()).isEqualTo(1L);
        assertThat(hist1.get().getState().get("step")).isEqualTo("init");

        // Load v2
        Optional<ContextSnapshot> hist2 = store.loadVersion("tenant-beta", "ctx-2", 2L);
        assertThat(hist2).isPresent();
        assertThat(hist2.get().getVersion()).isEqualTo(2L);
        assertThat(hist2.get().getState().get("step")).isEqualTo("processing");
    }

    @Test
    @DisplayName("Isolates contexts across multiple tenants")
    void testMultiTenantIsolation() {
        ContextSnapshot snapA = new ContextSnapshot("shared-id", "tenant-1", 1L, 1000L, Map.of("secret", "A"));
        ContextSnapshot snapB = new ContextSnapshot("shared-id", "tenant-2", 1L, 1000L, Map.of("secret", "B"));

        store.save(snapA);
        store.save(snapB);

        Optional<ContextSnapshot> resA = store.load("tenant-1", "shared-id");
        Optional<ContextSnapshot> resB = store.load("tenant-2", "shared-id");

        assertThat(resA).isPresent();
        assertThat(resB).isPresent();
        assertThat(resA.get().getState().get("secret")).isEqualTo("A");
        assertThat(resB.get().getState().get("secret")).isEqualTo("B");

        List<String> tenant1Contexts = store.listContexts("tenant-1");
        List<String> tenant2Contexts = store.listContexts("tenant-2");
        assertThat(tenant1Contexts).containsExactly("shared-id");
        assertThat(tenant2Contexts).containsExactly("shared-id");
    }

    @Test
    @DisplayName("Deletes context and removes from tenant index")
    void testDeleteContext() {
        ContextSnapshot snap = new ContextSnapshot("to-delete", "tenant-del", 1L, 1000L, Map.of("k", "v"));
        store.save(snap);

        assertThat(store.load("tenant-del", "to-delete")).isPresent();
        boolean deleted = store.delete("tenant-del", "to-delete");
        assertThat(deleted).isTrue();
        assertThat(store.load("tenant-del", "to-delete")).isEmpty();
        assertThat(store.listContexts("tenant-del")).doesNotContain("to-delete");
    }

    @Test
    @DisplayName("Rejects contextId containing colons or control characters")
    void testRejectsIllegalContextId() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                store.load("tenant1", "ctx:with:colon"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                store.load("tenant1", "ctx\r\ninjection"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                store.load("tenant1", ""));
    }

    @Test
    @DisplayName("Rejects tenantId containing colons or control characters")
    void testRejectsIllegalTenantId() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                store.load("tenant:evil", "ctx1"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                store.listContexts("tenant\nevil"));
    }

    @Test
    @DisplayName("clear() removes only this store's keys, never other data in Redis")
    void testClearIsScopedToPrefix() {
        RedisContextStore.InMemoryRedisAdapter redis = new RedisContextStore.InMemoryRedisAdapter();
        redis.set("other-app:session", "keep me");
        RedisContextStore scoped = new RedisContextStore("mine:", 0, redis);
        scoped.save(new ContextSnapshot("c1", "t1", 1L, 1L, Map.of("a", 1)));

        scoped.clear();

        assertThat(scoped.load("t1", "c1")).isEmpty();
        assertThat(redis.get("other-app:session")).isEqualTo("keep me");
    }

    @Test
    @DisplayName("delete() also removes the version-pinned snapshots")
    void testDeleteRemovesVersions() {
        store.save(new ContextSnapshot("c1", "t1", 1L, 1L, Map.of("a", 1)));
        store.save(new ContextSnapshot("c1", "t1", 2L, 2L, Map.of("a", 2)));

        assertThat(store.delete("t1", "c1")).isTrue();

        assertThat(store.loadVersion("t1", "c1", 1L)).isEmpty();
        assertThat(store.loadVersion("t1", "c1", 2L)).isEmpty();
        assertThat(store.listContexts("t1")).isEmpty();
    }
}
