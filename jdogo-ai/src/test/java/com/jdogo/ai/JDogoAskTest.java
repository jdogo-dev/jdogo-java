package com.jdogo.ai;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class JDogoAskTest {

    private static final List<Map<String, Object>> SAMPLE_DATA = List.of(
            Map.of("dept", "Engineering", "salary", 150000L, "active", true),
            Map.of("dept", "Engineering", "salary", 90000L, "active", true),
            Map.of("dept", "Legal", "salary", 180000L, "active", false),
            Map.of("dept", "Sales", "salary", 120000L, "active", true)
    );

    @Test
    public void testAskComputeRoute() {
        List<String> calls = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            calls.add(prompt);
            return Map.of(
                    "content", "count where dept = \"Engineering\"",
                    "tokens", Map.of("prompt_tokens", 120, "completion_tokens", 8, "total_tokens", 128)
            );
        };

        JDogoAI.AskResult res = JDogoAI.ask("How many engineers?", SAMPLE_DATA, mockLlm);
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0)).isEqualTo(com.jdogo.ai.compute.JDogoCompute.formatRoutingPrompt("How many engineers?", SAMPLE_DATA));
        assertThat(res.route()).isEqualTo("compute");
        assertThat(((Number) res.answer()).doubleValue()).isEqualTo(2.0);
        assertThat(res.fallbackUsed()).isFalse();
        assertThat(res.expression()).isEqualTo("count where dept = \"Engineering\"");
        assertThat(res.tokens().get("total_tokens")).isEqualTo(128);
    }

    @Test
    public void testAskNeedRowsRoute() {
        List<String> prompts = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            prompts.add(prompt);
            if (prompts.size() == 1) {
                return Map.of("content", "NEED_ROWS", "tokens", Map.of("prompt_tokens", 100, "total_tokens", 102));
            }
            return Map.of("content", "Engineering has 2 active members.", "tokens", Map.of("prompt_tokens", 500, "total_tokens", 520));
        };

        JDogoAI.AskResult res = JDogoAI.ask("Which department has the most active users?", SAMPLE_DATA, mockLlm);
        assertThat(prompts).hasSize(2);
        assertThat(prompts.get(0)).isEqualTo(com.jdogo.ai.compute.JDogoCompute.formatRoutingPrompt("Which department has the most active users?", SAMPLE_DATA));
        assertThat(prompts.get(1)).contains("Data (4 rows):");
        assertThat(res.route()).isEqualTo("rows");
        assertThat(res.answer()).isEqualTo("Engineering has 2 active members.");
        assertThat(res.fallbackUsed()).isTrue();
        assertThat(res.fallbackReason()).isEqualTo("need_rows");
        assertThat(res.tokens().get("total_tokens")).isEqualTo(622);
    }

    @Test
    public void testAskUnparseableFallsBack() {
        List<String> prompts = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            prompts.add(prompt);
            if (prompts.size() == 1) {
                return "We need to count the rows.";
            }
            return "Total is 4.";
        };

        JDogoAI.AskResult res = JDogoAI.ask("Count users", SAMPLE_DATA, mockLlm);
        assertThat(prompts).hasSize(2);
        assertThat(res.route()).isEqualTo("rows");
        assertThat(res.fallbackUsed()).isTrue();
        assertThat(res.fallbackReason()).isEqualTo("unparseable");
        assertThat(res.answer()).isEqualTo("Total is 4.");
    }

    @Test
    public void testAskExecutionErrorFallsBack() {
        List<String> prompts = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            prompts.add(prompt);
            if (prompts.size() == 1) {
                return "count where nonexistent = \"foo\"";
            }
            return "Fallback answer 42";
        };

        JDogoAI.AskResult res = JDogoAI.ask("Count unknown", SAMPLE_DATA, mockLlm);
        assertThat(prompts).hasSize(2);
        assertThat(res.route()).isEqualTo("rows");
        assertThat(res.fallbackUsed()).isTrue();
        assertThat(res.fallbackReason()).isEqualTo("execution_error");
        assertThat(res.answer()).isEqualTo("Fallback answer 42");
    }

    @Test
    public void testAskFallbackDisabled() {
        List<String> prompts = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            prompts.add(prompt);
            return "NEED_ROWS";
        };

        JDogoAI.AskResult res = JDogoAI.ask("Need rows question", SAMPLE_DATA, mockLlm, JDogoAI.AskOptions.DEFAULT.withFallback(false));
        assertThat(prompts).hasSize(1);
        assertThat(res.answer()).isNull();
        assertThat(res.fallbackUsed()).isFalse();
        assertThat(res.fallbackReason()).isEqualTo("need_rows");
    }

    @Test
    public void testAskGroupByFallsBackByDefault() {
        List<String> prompts = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            prompts.add(prompt);
            if (prompts.size() == 1) {
                return "group by dept with count";
            }
            return "Engineering has 2 members.";
        };

        JDogoAI.AskResult res = JDogoAI.ask("Which department has the most users?", SAMPLE_DATA, mockLlm);
        assertThat(prompts).hasSize(2);
        assertThat(res.route()).isEqualTo("rows");
        assertThat(res.fallbackUsed()).isTrue();
        assertThat(res.fallbackReason()).isEqualTo("group_by_disabled");
        assertThat(res.answer()).isEqualTo("Engineering has 2 members.");
    }

    @Test
    public void testAskGroupByRunsWhenAllowed() {
        List<String> prompts = new ArrayList<>();
        JDogoAI.LLMCaller mockLlm = prompt -> {
            prompts.add(prompt);
            return "group by dept with count";
        };

        JDogoAI.AskResult res = JDogoAI.ask("Which department has the most users?", SAMPLE_DATA, mockLlm, JDogoAI.AskOptions.DEFAULT.withGroupBy(true));
        assertThat(prompts).hasSize(1);
        assertThat(res.route()).isEqualTo("compute");
        assertThat(res.fallbackUsed()).isFalse();
        assertThat(res.fallbackReason()).isNull();
        assertThat(res.answer()).isEqualTo("Engineering");
    }

    @Test
    public void testAskGroundedComputeRowRefsAndCheck() {
        List<Map<String, Object>> dataWithId = List.of(
                Map.of("order_id", "ORD-1", "status", "SHIPPED", "amount", 100),
                Map.of("order_id", "ORD-2", "status", "PENDING", "amount", 200),
                Map.of("order_id", "ORD-3", "status", "SHIPPED", "amount", 300)
        );
        JDogoAI.LLMCaller mockLlm = prompt -> "count where status = \"SHIPPED\"";
        JDogoAI.AskResult res = JDogoAI.ask("How many shipped?", dataWithId, mockLlm);
        assertThat(res.route()).isEqualTo("compute");
        assertThat(((Number) res.answer()).doubleValue()).isEqualTo(2.0);
        assertThat(res.matchedRows()).isEqualTo(2);
        assertThat(res.rowRefs()).containsExactly("ORD-1", "ORD-3");
        assertThat(res.check()).isEqualTo("passed");
        assertThat(res.expression()).isEqualTo("count where status = \"SHIPPED\"");
    }
}
