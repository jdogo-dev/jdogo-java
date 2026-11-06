package com.jdogo.context.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

public class ContextEngineTest {

    @Test
    public void testSnapshotCreationWireRoundTrip() throws Exception {
        ContextEngine engine = new ContextEngine();

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("user_id", "101");
        state.put("user_name", "Alice");
        state.put("balance", "1250.50");

        ContextSnapshot snapshot = engine.createSnapshot("tenant_corp", "session-42", state);
        assertNotNull(snapshot);
        assertEquals(1, snapshot.getVersion());
        assertEquals("tenant_corp", snapshot.getTenantId());
        assertEquals("session-42", snapshot.getContextId());
        assertNotNull(snapshot.getStateHash());

        String wire = snapshot.toWireFormat();
        assertTrue(wire.startsWith("!JDOGO/2 @mode SNAPSHOT"));

        ContextSnapshot parsed = ContextSnapshot.fromWireFormat(wire);
        assertEquals(snapshot.getVersion(), parsed.getVersion());
        assertEquals(snapshot.getContextId(), parsed.getContextId());
        assertEquals(snapshot.getStateHash(), parsed.getStateHash());
        assertEquals("Alice", parsed.getState().get("user_name"));
    }

    @Test
    public void testDiffAndAtomicDeltaApplication() throws Exception {
        ContextEngine engine = new ContextEngine();

        Map<String, Object> initial = new LinkedHashMap<>();
        initial.put("tier", "SILVER");
        initial.put("balance", "430.00");

        ContextSnapshot v1 = engine.createSnapshot("t1", "cust-102", initial);

        Map<String, Object> updated = new LinkedHashMap<>();
        updated.put("tier", "GOLD"); // changed
        updated.put("balance", "430.00"); // unchanged
        updated.put("discountCode", "VIP2026"); // added

        ContextDelta delta = engine.diff(v1, updated);
        assertEquals(2, delta.mutations().size());
        assertEquals(1, delta.baseVersion());
        assertEquals(2, delta.targetVersion());

        String deltaWire = delta.toWireFormat();
        assertTrue(deltaWire.startsWith("!JDOGO/2 @mode DELTA"));

        ContextDelta parsedDelta = ContextDelta.fromWireFormat(deltaWire);
        ContextSnapshot v2 = engine.apply(v1, parsedDelta);

        assertEquals(2, v2.getVersion());
        assertEquals("GOLD", v2.getState().get("tier"));
        assertEquals("430.00", v2.getState().get("balance"));
        assertEquals("VIP2026", v2.getState().get("discountCode"));
        assertNotEquals(v1.getStateHash(), v2.getStateHash());
    }

    @Test
    public void testDeltaMismatchThrowsException() {
        ContextEngine engine = new ContextEngine();

        ContextSnapshot v1 = engine.createSnapshot("t1", "s1", Map.of("k", "v"));
        ContextDelta staleDelta = new ContextDelta("s1", "t1", 99, 100, List.of(DeltaMutation.set("k", "v2")));

        assertThrows(IllegalStateException.class, () -> engine.apply(v1, staleDelta));
    }

    @Test
    public void testReferenceResolution() {
        ContextEngine engine = new ContextEngine();
        ContextSnapshot s = engine.createSnapshot("t", "c", Map.of("customer/101", "Alice"));

        Object resolved = engine.resolveReference(s, "customer/101");
        assertEquals("Alice", resolved);

        Object resolvedDirective = engine.resolveReference(s, "@use customer/101");
        assertEquals("Alice", resolvedDirective);
    }
}
