package com.jdogo.context.store;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.jdogo.context.core.ContextSnapshot;

public class InMemoryContextStoreTest {

    @Test
    public void testTenantIsolationAndVersionHistory() {
        ContextStore store = new InMemoryContextStore();

        ContextSnapshot snapTenant1V1 = new ContextSnapshot("ctx-1", "tenant-alpha", 1, System.currentTimeMillis(), Map.of("a", "1"));
        ContextSnapshot snapTenant1V2 = new ContextSnapshot("ctx-1", "tenant-alpha", 2, System.currentTimeMillis(), Map.of("a", "2"));
        ContextSnapshot snapTenant2V1 = new ContextSnapshot("ctx-1", "tenant-beta", 1, System.currentTimeMillis(), Map.of("b", "99"));

        store.save(snapTenant1V1);
        store.save(snapTenant1V2);
        store.save(snapTenant2V1);

        // Verify latest for tenant-alpha is V2
        var loadedAlpha = store.load("tenant-alpha", "ctx-1");
        assertTrue(loadedAlpha.isPresent());
        assertEquals(2, loadedAlpha.get().getVersion());
        assertEquals("2", loadedAlpha.get().getState().get("a"));

        // Verify specific version
        var loadedAlphaV1 = store.loadVersion("tenant-alpha", "ctx-1", 1);
        assertTrue(loadedAlphaV1.isPresent());
        assertEquals("1", loadedAlphaV1.get().getState().get("a"));

        // Verify tenant isolation: tenant-beta gets its own context state
        var loadedBeta = store.load("tenant-beta", "ctx-1");
        assertTrue(loadedBeta.isPresent());
        assertEquals("99", loadedBeta.get().getState().get("b"));

        // Verify listing
        var alphaContexts = store.listContexts("tenant-alpha");
        assertEquals(1, alphaContexts.size());
        assertEquals("ctx-1", alphaContexts.get(0));
    }
}
