package com.jdogo.ai.optimizer;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

/** onReceipt: a listener sees every optimize() receipt and can never break optimize(). */
class OnReceiptTest {

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", i);
            r.put("name", "user " + i);
            r.put("active", i % 2 == 0);
            rows.add(r);
        }
        return rows;
    }

    @Test
    void listenerGetsEachReceipt() throws Exception {
        List<Map<String, Object>> seen = new ArrayList<>();
        JDogoOptimizer optimizer = JDogoOptimizer.create();
        OptimizedPayload p;
        try (AutoCloseable stop = JDogoOptimizer.onReceipt(seen::add)) {
            p = optimizer.optimize(rows());
            optimizer.optimize(List.of(Map.of("a", 1)));
        }
        assertEquals(2, seen.size());
        assertEquals(p.receipt(), seen.get(0));
    }

    @Test
    void listenerGetsACopy() throws Exception {
        OptimizedPayload p;
        try (AutoCloseable stop = JDogoOptimizer.onReceipt(r -> ((List<?>) r.get("candidates")).clear())) {
            p = JDogoOptimizer.create().optimize(rows());
        }
        assertFalse(((List<?>) p.receipt().get("candidates")).isEmpty());
    }

    @Test
    void closeStopsCalls() throws Exception {
        List<Map<String, Object>> seen = new ArrayList<>();
        AutoCloseable stop = JDogoOptimizer.onReceipt(seen::add);
        stop.close();
        stop.close();
        JDogoOptimizer.create().optimize(rows());
        assertTrue(seen.isEmpty());
    }

    @Test
    void failingListenerDoesNotBreakOptimize() throws Exception {
        OptimizedPayload p;
        try (AutoCloseable stop = JDogoOptimizer.onReceipt(r -> { throw new IllegalStateException("metrics backend down"); })) {
            p = JDogoOptimizer.create().optimize(rows());
        }
        assertNotNull(p.content());
    }
}
