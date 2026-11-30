package com.jdogo.ai.compute;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class JDogoComputeTest {

    @Test
    public void testBasicAggregates() {
        List<Map<String, Object>> data = List.of(
                Map.of("dept", "Legal", "role", "Director", "salary", 150000L, "active", true),
                Map.of("dept", "Legal", "role", "Analyst", "salary", 80000L, "active", true),
                Map.of("dept", "Sales", "role", "Director", "salary", 160000L, "active", false),
                Map.of("dept", "Finance", "role", "Manager", "salary", 120000L, "active", true)
        );

        JDogoCompute.ComputeResult countRes = JDogoCompute.runCompute("count where dept = \"Legal\"", data);
        assertThat(countRes.ok()).isTrue();
        assertThat(countRes.value()).isEqualTo(2.0);

        JDogoCompute.ComputeResult sumRes = JDogoCompute.runCompute("sum(salary) where dept in [\"Legal\", \"Sales\"]", data);
        assertThat(sumRes.ok()).isTrue();
        assertThat(sumRes.value()).isEqualTo(390000.0);

        JDogoCompute.ComputeResult avgRes = JDogoCompute.runCompute("avg(salary) where active = true", data);
        assertThat(avgRes.ok()).isTrue();
        assertThat(avgRes.value()).isEqualTo((150000.0 + 80000.0 + 120000.0) / 3.0);

        JDogoCompute.ComputeResult minRes = JDogoCompute.runCompute("min(salary)", data);
        assertThat(minRes.ok()).isTrue();
        assertThat(minRes.value()).isEqualTo(80000.0);

        JDogoCompute.ComputeResult maxRes = JDogoCompute.runCompute("max(salary)", data);
        assertThat(maxRes.ok()).isTrue();
        assertThat(maxRes.value()).isEqualTo(160000.0);
    }

    @Test
    public void testInjectionAttemptsFail() {
        List<Map<String, Object>> data = List.of(Map.of("id", 1));

        assertThat(JDogoCompute.runCompute("count; drop table", data).ok()).isFalse();
        assertThat(JDogoCompute.runCompute("__import__('os')", data).ok()).isFalse();
        assertThat(JDogoCompute.runCompute("`count`", data).ok()).isFalse();
    }

    @Test
    public void testParseAnswer() {
        assertThat(JDogoCompute.parseComputeAnswer("count where dept = \"Legal\""))
                .isEqualTo("count where dept = \"Legal\"");

        assertThat(JDogoCompute.parseComputeAnswer("```\ncount where dept = \"Legal\"\n```"))
                .isEqualTo("count where dept = \"Legal\"");

        assertThat(JDogoCompute.parseComputeAnswer("Expression: count where dept = \"Legal\""))
                .isEqualTo("count where dept = \"Legal\"");
        assertThat(JDogoCompute.parseComputeAnswer("Expression: count where dept = \"Legal\" (this counts)"))
                .isNull();
        assertThat(JDogoCompute.parseComputeAnswer("We need to count the rows."))
                .isNull();
        assertThat(JDogoCompute.parseComputeAnswer("count where status = \"SETTLED\" - count where status = \"FAILED\""))
                .isNull();
    }

    @Test
    public void testSchemaCard() {
        List<Map<String, Object>> data = List.of(
                Map.of("dept", "Legal", "role", "Director", "salary", 150000L, "active", true),
                Map.of("dept", "Legal", "role", "Analyst", "salary", 80000L, "active", true),
                Map.of("dept", "Sales", "role", "Director", "salary", 160000L, "active", false),
                Map.of("dept", "Finance", "role", "Manager", "salary", 120000L, "active", true)
        );

        String card = JDogoCompute.generateSchemaCard(data);
        assertThat(card).contains("Table: 4 rows");
        assertThat(card).contains("- dept (string): [\"Finance\", \"Legal\", \"Sales\"]");
        assertThat(card).contains("- active (boolean): [false, true]");
    }

    @Test
    public void testComputeLimits() {
        // 1. Long expression (> 10,000 chars) rejected quickly
        String longExpr = "count where " + String.join(" and ", java.util.Collections.nCopies(600, "active = true"));
        assertThat(longExpr.length()).isGreaterThan(10000);
        JDogoCompute.ComputeResult resLong = JDogoCompute.runCompute(longExpr, List.of(Map.of("active", true)));
        assertThat(resLong.ok()).isFalse();
        assertThat(resLong.error()).contains("Expression too long");

        // 2. Deeply nested expression rejected quickly
        String deepExpr = "count where " + "(".repeat(33) + "active = true" + ")".repeat(33);
        JDogoCompute.ComputeResult resDeep = JDogoCompute.runCompute(deepExpr, List.of(Map.of("active", true)));
        assertThat(resDeep.ok()).isFalse();
        assertThat(resDeep.error()).contains("Expression nested too deeply");

        // 3. Dataset > 1,000,000 rows fails with clear error
        List<Map<String, Object>> hugeData = java.util.Collections.nCopies(1_000_001, Map.of("active", true));
        JDogoCompute.ComputeResult resHuge = JDogoCompute.runCompute("count", hugeData);
        assertThat(resHuge.ok()).isFalse();
        assertThat(resHuge.error()).isEqualTo("Dataset exceeds maximum limit of 1,000,000 rows");

        // 4. A filtered aggregate over 1,000,000 rows finishes within a fixed time
        List<Map<String, Object>> millionData = new java.util.ArrayList<>(1_000_000);
        long expected = 0;
        for (int i = 0; i < 1_000_000; i++) {
            millionData.add(Map.of("active", true, "qty", i % 7));
            expected += i % 7;
        }
        long t0 = System.nanoTime();
        JDogoCompute.ComputeResult resMillion = JDogoCompute.runCompute("sum(qty) where active = true", millionData);
        double seconds = (System.nanoTime() - t0) / 1e9;
        assertThat(resMillion.ok()).isTrue();
        assertThat(((Number) resMillion.value()).doubleValue()).isEqualTo((double) expected);
        assertThat(seconds).as("1M-row filtered sum took %.2fs", seconds).isLessThan(5.0);
    }
}
