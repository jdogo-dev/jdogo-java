package com.jdogo.ai;

import com.jdogo.JDogo;
import com.jdogo.ai.optimizer.JDogoOptimizer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** 3.0: optimize, onReceipt and ask in jdogo-ai. */
class JDogoAIApiTest {

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", i);
            r.put("city", "Berlin");
            out.add(r);
        }
        return out;
    }

    @Test
    void optimizeGivesTheSharedReceipt() {
        List<Map<String, Object>> data = rows(30);
        OptimizeResult res = JDogoAI.optimize(data);
        Map<String, Object> engine = JDogoOptimizer.create().optimize(data).receipt();
        Receipt r = res.receipt();
        assertThat(r.chosen()).isEqualTo("jdogo");
        assertThat(r.reason()).isEqualTo("fewest tokens");
        assertThat(r.savedTokens()).isEqualTo(engine.get("savedTokens"));
        assertThat(r.candidates()).extracting(Receipt.Candidate::format).containsExactly("jdogo", "json");
        assertThat(JDogo.decode(res.text())).isEqualTo(data);
        // toMap gives back the engine's map, apart from the timing
        Map<String, Object> m = new LinkedHashMap<>(r.toMap());
        Map<String, Object> e = new LinkedHashMap<>(engine);
        m.remove("encodeMs");
        e.remove("encodeMs");
        assertThat(m).isEqualTo(e);
    }

    @Test
    void jsonWhenThatIsCheaper() {
        Receipt r = JDogoAI.optimize(List.of(Map.of("a", 1))).receipt();
        assertThat(r.chosen()).isEqualTo("json");
    }

    @Test
    void budget() {
        Receipt r = JDogoAI.optimize(rows(30), OptimizeOptions.builder().tokenBudget(5).build()).receipt();
        assertThat(r.budgetTokens()).isEqualTo(5);
        assertThat(r.overBudget()).isTrue();
        assertThat(r.toMap()).containsEntry("overBudget", true);
    }

    @Test
    void onReceiptGetsTypedReceipts() throws Exception {
        AtomicReference<Receipt> seen = new AtomicReference<>();
        try (AutoCloseable stop = JDogoAI.onReceipt(seen::set)) {
            JDogoAI.optimize(rows(30));
        }
        assertThat(seen.get()).isNotNull();
        assertThat(seen.get().chosen()).isEqualTo("jdogo");
        seen.set(null);
        JDogoAI.optimize(rows(30));
        assertThat(seen.get()).as("removed after close").isNull();
    }

    @Test
    void askOptions() {
        assertThat(JDogoAI.AskOptions.DEFAULT.fallbackEnabled()).isTrue();
        assertThat(JDogoAI.AskOptions.DEFAULT.allowGroupBy()).isFalse();
        JDogoAI.AskResult res = JDogoAI.ask("How many rows are there?", rows(4), prompt -> "count");
        assertThat(((Number) res.answer()).doubleValue()).isEqualTo(4.0);
        assertThat(res.route()).isEqualTo("compute");
    }
}
