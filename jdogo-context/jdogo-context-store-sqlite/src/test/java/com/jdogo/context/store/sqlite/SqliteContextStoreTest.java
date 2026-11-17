package com.jdogo.context.store.sqlite;

import com.jdogo.context.core.ContextSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SqliteContextStoreTest {

    private SqliteContextStore store;

    @BeforeEach
    void setUp() {
        // Use in-memory H2 database in MySQL/Postgres compatible mode
        store = SqliteContextStore.open("jdbc:h2:mem:test_jdogo_edge;DB_CLOSE_DELAY=-1;MODE=PostgreSQL");
        store.clear();
    }

    @Test
    @DisplayName("Saves and loads latest context snapshot from embedded store")
    void testSaveAndLoadLatest() {
        ContextSnapshot snapshot = new ContextSnapshot(
                "agent-session-101",
                "tenant-edge-alpha",
                1L,
                System.currentTimeMillis(),
                Map.of("task", "local_vector_search", "top_k", 5)
        );

        store.save(snapshot);

        Optional<ContextSnapshot> loaded = store.load("tenant-edge-alpha", "agent-session-101");
        assertThat(loaded).isPresent();
        assertThat(loaded.get().getContextId()).isEqualTo("agent-session-101");
        assertThat(loaded.get().getVersion()).isEqualTo(1L);
        assertThat(loaded.get().getState().get("task")).isEqualTo("local_vector_search");
        assertThat(loaded.get().getStateHash()).isEqualTo(snapshot.getStateHash());
    }

    @Test
    @DisplayName("Supports version-pinned historical context loading")
    void testLoadHistoricalVersion() {
        long now = System.currentTimeMillis();
        ContextSnapshot v1 = new ContextSnapshot("ctx-edge-2", "tenant-beta", 1L, now, Map.of("step", "init"));
        ContextSnapshot v2 = new ContextSnapshot("ctx-edge-2", "tenant-beta", 2L, now + 100, Map.of("step", "executing"));
        ContextSnapshot v3 = new ContextSnapshot("ctx-edge-2", "tenant-beta", 3L, now + 200, Map.of("step", "finished"));

        store.save(v1);
        store.save(v2);
        store.save(v3);

        Optional<ContextSnapshot> latest = store.load("tenant-beta", "ctx-edge-2");
        assertThat(latest).isPresent();
        assertThat(latest.get().getVersion()).isEqualTo(3L);
        assertThat(latest.get().getState().get("step")).isEqualTo("finished");

        Optional<ContextSnapshot> historical = store.loadVersion("tenant-beta", "ctx-edge-2", 1L);
        assertThat(historical).isPresent();
        assertThat(historical.get().getVersion()).isEqualTo(1L);
        assertThat(historical.get().getState().get("step")).isEqualTo("init");
    }

    @Test
    @DisplayName("Lists contexts and deletes by tenant and context ID")
    void testListAndDelete() {
        store.save(new ContextSnapshot("ctx-a", "tenant-1", 1L, System.currentTimeMillis(), Map.of("k", "v1")));
        store.save(new ContextSnapshot("ctx-b", "tenant-1", 1L, System.currentTimeMillis(), Map.of("k", "v2")));

        List<String> list = store.listContexts("tenant-1");
        assertThat(list).containsExactlyInAnyOrder("ctx-a", "ctx-b");

        store.delete("tenant-1", "ctx-a");
        assertThat(store.load("tenant-1", "ctx-a")).isEmpty();
        assertThat(store.load("tenant-1", "ctx-b")).isPresent();

        store.vacuumCompaction();
    }
}
