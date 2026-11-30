package com.jdogo.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

public class McpToolOptimizerTest {

    public record ServerMetric(String hostname, double cpu, double memory, boolean healthy) {}

    @Test
    public void testMcpOptimizationPreservesProtocolAndCompactsText() {
        McpToolOptimizer optimizer = new McpToolOptimizer();

        List<ServerMetric> metrics = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            metrics.add(new ServerMetric("srv-eu-" + i, 12.5 + i, 64.0, true));
        }

        McpToolResponse response = optimizer.optimize(metrics, Map.of("tool_name", "get_server_metrics"));
        assertNotNull(response);
        assertFalse(response.isError());
        assertEquals(1, response.getContent().size());
        assertEquals("text", response.getContent().get(0).type());

        assertTrue(response.getMetadata().containsKey("jdogo_optimized"));
        assertTrue(response.getMetadata().containsKey("jdogo_format"));
        assertTrue(response.getContent().get(0).text().contains("srv-eu-")); // may be lifted into a ^prefix header
    }
}
