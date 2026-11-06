package com.jdogo.ai.optimizer;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.jdogo.api.FormatMode;
import com.jdogo.api.OptimizationStrategy;

public class JDogoOptimizerTest {

    public record Row(int id, String name, double value) {}

    @Test
    public void testOptimizerSelectsCompactForTabularData() {
        JDogoOptimizer optimizer = JDogoOptimizer.builder()
                .formats(FormatMode.JSON, FormatMode.COMPACT, FormatMode.TOON)
                .strategy(OptimizationStrategy.MINIMUM_TOKENS)
                .build();

        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            rows.add(new Row(i, "Item_" + i, i * 1.5));
        }

        OptimizedPayload payload = optimizer.optimize(rows);
        assertNotNull(payload);
        // On uniform rows, COMPACT or TOON should beat JSON significantly
        assertTrue(payload.tokenReductionPercent() > 20.0, "Expected > 20% token reduction, got: " + payload.tokenReductionPercent());
        assertNotEquals(FormatMode.JSON, payload.format());
        assertNotNull(payload.explanation());
    }

    @Test
    public void testOptimizerWithCompatibilityStrategy() {
        JDogoOptimizer optimizer = JDogoOptimizer.builder()
                .formats(FormatMode.JSON, FormatMode.COMPACT)
                .strategy(OptimizationStrategy.MAXIMUM_COMPATIBILITY)
                .build();

        OptimizedPayload payload = optimizer.optimize(new Row(1, "test", 42.0));
        assertEquals(FormatMode.JSON, payload.format());
    }
}
