package com.jdogo.ai;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CostEstimatorTest {

    private static List<Map<String, Object>> users(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i); m.put("name", "User " + i); m.put("role", i % 3 == 0 ? "Analyst" : "Engineer");
            m.put("email", "user" + i + "@acme.io"); m.put("active", i % 2 == 0);
            rows.add(m);
        }
        return rows;
    }

    @Test
    void jdogoCostsLessThanJsonAndTheArithmeticAddsUp() {
        var p = CostEstimator.Pricing.of(0.15, 0.60);
        var t = new CostEstimator.Traffic(1_000_000, "How many users have role Analyst?", 5, 0.0);
        var e = CostEstimator.estimate(users(100), "gpt-4o-mini", p, t);
        assertTrue(e.jdogo().prefixTokens() < e.json().prefixTokens(), e.summary());
        assertTrue(e.monthlySavings() > 0 && e.savingsPercent() > 20, e.summary());
        double expected = ((e.json().prefixTokens() + e.json().questionTokens()) * 0.15 + 5 * 0.60) / 1e6;
        assertEquals(expected, e.json().costPerCall(), 1e-12);
        assertEquals(e.json().costPerCall() * 1_000_000, e.json().monthlyCost(), 1e-6);
        assertEquals(e.json().monthlyCost() - e.jdogo().monthlyCost(), e.monthlySavings(), 1e-9);
    }

    @Test
    void cachingAndLongOutputsShrinkTheShareSaved() {
        var data = users(100);
        var q = "How many users have role Analyst?";
        var plain = CostEstimator.estimate(data, "gpt-4o-mini", CostEstimator.Pricing.of(0.15, 0.60), new CostEstimator.Traffic(1000, q, 5, 0.0));
        var cached = CostEstimator.estimate(data, "gpt-4o-mini", new CostEstimator.Pricing(0.15, 0.60, 0.075), new CostEstimator.Traffic(1000, q, 5, 1.0));
        var verbose = CostEstimator.estimate(data, "gpt-4o-mini", CostEstimator.Pricing.of(0.15, 0.60), new CostEstimator.Traffic(1000, q, 2000, 0.0));
        assertTrue(cached.monthlySavings() < plain.monthlySavings());
        assertTrue(verbose.savingsPercent() < plain.savingsPercent());
        assertEquals(plain.inputTokenSavingsPercent(), verbose.inputTokenSavingsPercent(), 1e-9);
    }

    @Test
    void rejectsInvalidInputs() {
        assertThrows(IllegalArgumentException.class, () -> new CostEstimator.Traffic(1, "q", 1, 1.5));
        assertThrows(IllegalArgumentException.class, () -> new CostEstimator.Pricing(-1, 0, 0));
    }
}
