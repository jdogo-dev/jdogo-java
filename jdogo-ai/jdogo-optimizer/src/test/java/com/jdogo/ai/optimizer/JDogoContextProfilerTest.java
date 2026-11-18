package com.jdogo.ai.optimizer;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class JDogoContextProfilerTest {

    @Test
    public void testContextEconomyCalculation() {
        JDogoContextProfiler profiler = new JDogoContextProfiler();

        // 2,000 rows simulation: 98,810 JSON tokens vs 56,487 JDogo tokens
        int baselineTokens = 98_810;
        int jdogoTokens = 56_487;
        int baselineBytes = 286_690;
        int jdogoBytes = 125_635;

        JDogoContextProfiler.ContextEconomyReport report = profiler.profileTokens(
                baselineTokens, jdogoTokens, baselineBytes, jdogoBytes
        );

        assertThat(report.tokensSaved()).isEqualTo(42_323);
        assertThat(report.tokenReductionPercent()).isGreaterThan(42.0);
        assertThat(report.capacityMultiplier()).isGreaterThan(1.7);
        assertThat(report.modelSavings()).isNotEmpty();

        // Check GPT-4o savings
        JDogoContextProfiler.ModelCostSavings gpt4o = report.modelSavings().stream()
                .filter(m -> "gpt-4o".equals(m.model().id()))
                .findFirst()
                .orElseThrow();

        // 42,323 tokens saved * $2.50 / 1M = ~$0.1058 per prompt
        assertThat(gpt4o.savingsPerCall()).isGreaterThan(0.10);
        // Per 10k calls = ~$1,058 saved
        assertThat(gpt4o.savingsPer10kCalls()).isGreaterThan(1000.0);
        // Per 1M calls = ~$105,807 saved
        assertThat(gpt4o.savingsPer1mCalls()).isGreaterThan(100_000.0);

        // Prefill latency reduction
        assertThat(gpt4o.prefillLatencyReductionMs()).isGreaterThan(200.0);

        // Check Claude 3.5 Sonnet savings
        JDogoContextProfiler.ModelCostSavings sonnet = report.modelSavings().stream()
                .filter(m -> "claude-3-5-sonnet".equals(m.model().id()))
                .findFirst()
                .orElseThrow();
        assertThat(sonnet.savingsPer1mCalls()).isGreaterThan(120_000.0);

        // Markdown table generation
        String table = report.formattedMarkdownTable();
        assertThat(table).contains("GPT-4o").contains("Claude 3.5 Sonnet").contains("$");
    }

    @Test
    public void testDatasetProfiling() {
        JDogoContextProfiler profiler = new JDogoContextProfiler();
        List<Map<String, Object>> dataset = List.of(
                Map.of("id", 1, "name", "Alice", "score", 95.5),
                Map.of("id", 2, "name", "Bob", "score", 88.0),
                Map.of("id", 3, "name", "Charlie", "score", 72.0)
        );

        JDogoContextProfiler.ContextEconomyReport report = profiler.profile(dataset);
        assertThat(report).isNotNull();
        assertThat(report.summaryHeadline()).contains("JDogo");
    }
}
