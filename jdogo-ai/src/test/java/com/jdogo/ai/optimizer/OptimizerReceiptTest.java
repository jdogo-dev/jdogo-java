package com.jdogo.ai.optimizer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.api.FormatMode;
import com.jdogo.api.OptimizationStrategy;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class OptimizerReceiptTest {

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> data = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", i);
            row.put("name", "item_" + i);
            data.add(row);
        }
        return data;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> candidates(Map<String, Object> receipt) {
        return (List<Map<String, Object>>) receipt.get("candidates");
    }

    @Test
    void receiptFieldsAndNetSaving() {
        OptimizedPayload p = JDogoOptimizer.create().optimize(rows(20));
        Map<String, Object> r = p.receipt();
        assertThat(r.keySet()).containsExactly("chosen", "reason", "tokenizer", "candidates", "instructionTokens",
                "savedTokens", "savedPercent", "fallback", "encodeMs", "rejected");
        assertThat((List<?>) r.get("rejected")).isEmpty();
        assertThat(r.get("chosen")).isEqualTo("jdogo");
        assertThat(r.get("reason")).isEqualTo(JDogoOptimizer.REASON_FEWEST);
        assertThat(r.get("tokenizer")).isEqualTo("o200k_base (measured)");
        assertThat(candidates(r)).extracting(c -> c.get("format")).containsExactly("jdogo", "json");
        int jd = (int) candidates(r).get(0).get("tokens"), js = (int) candidates(r).get(1).get("tokens");
        assertThat(r.get("savedTokens")).isEqualTo(js - jd - (int) r.get("instructionTokens"));
        assertThat((int) r.get("instructionTokens")).isPositive();
        assertThat(r.get("fallback")).isNull();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rejected(Map<String, Object> receipt) {
        return (List<Map<String, Object>>) receipt.get("rejected");
    }

    @Test
    void aFormatThatDoesNotRoundTripIsListedWithItsReason() {
        Map<String, Object> r = JDogoOptimizer.builder().formats(FormatMode.COMPACT, FormatMode.JSON).build()
                .optimize(List.of(Map.of("a", Double.NaN))).receipt();
        assertThat(r.get("chosen")).isEqualTo("json");
        assertThat(rejected(r)).containsExactly(Map.of("format", "jdogo", "reason", JDogoOptimizer.REJECT_NOT_LOSSLESS));
    }

    @Test
    void aFormatThatThrowsIsListedAsAnEncodeError() {
        Map<String, Object> r = JDogoOptimizer.builder().formats(FormatMode.COMPACT, FormatMode.JSON).build()
                .optimize(List.of(new byte[]{1, 2})).receipt();
        assertThat(rejected(r)).singleElement().satisfies(m -> {
            assertThat(m.get("format")).isEqualTo("jdogo");
            assertThat(m.get("reason")).isEqualTo(JDogoOptimizer.REJECT_ENCODE_ERROR); // "encode error", as in Python and TypeScript
        });
    }

    @Test
    void budgetFieldsAppearOnlyWithABudget() {
        assertThat(JDogoOptimizer.create().optimize(rows(20)).receipt()).doesNotContainKeys("budgetTokens", "overBudget");

        Map<String, Object> roomy = JDogoOptimizer.builder().tokenBudget(100_000).build().optimize(rows(20)).receipt();
        assertThat(roomy.get("budgetTokens")).isEqualTo(100_000);
        assertThat(roomy.get("overBudget")).isEqualTo(false);
    }

    @Test
    void aBudgetNoFormatMeetsIsReportedAsOver() {
        Map<String, Object> r = JDogoOptimizer.builder().tokenBudget(5).build().optimize(rows(20)).receipt();
        assertThat(r.get("reason")).isEqualTo("token budget");
        assertThat(r.get("budgetTokens")).isEqualTo(5);
        assertThat(r.get("overBudget")).isEqualTo(true);
    }

    @Test
    void instructionCanCostMoreThanJdogoSaves() {
        List<Map<String, Object>> data = List.of(Map.of("a", 1), Map.of("a", 3), Map.of("a", 5));
        OptimizedPayload p = JDogoOptimizer.create().optimize(data);
        assertThat(p.receipt().get("chosen")).isEqualTo("json");
        assertThat(p.receipt().get("reason")).isEqualTo(JDogoOptimizer.REASON_INSTRUCTION);
        assertThat(p.format()).isEqualTo(FormatMode.JSON);
    }

    @Test
    void toonIsDroppedWhenItLosesColumns() {
        List<Object> uneven = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            uneven.add(Map.of("a", 1));
            uneven.add(new LinkedHashMap<>(Map.of("b", 2)));
            uneven.add(Map.of("a", 4, "d", List.of(1)));
        }
        OptimizedPayload p = JDogoOptimizer.builder()
                .formats(FormatMode.COMPACT, FormatMode.JSON).build().optimize(uneven);
        assertThat(DocCodec.encode(DocCodec.decode(p.content()))).isEqualTo(DocCodec.encode(uneven));
    }

    @Test
    void aSingleRequestedFormatIsStillUsed() {
        // The playground's compact endpoint asks for one format and must get it, whatever it costs.
        OptimizedPayload p = JDogoOptimizer.builder().formats(FormatMode.COMPACT)
                .strategy(OptimizationStrategy.BALANCED).build().optimize(List.of(Map.of("a", 1)));
        assertThat(p.format()).isEqualTo(FormatMode.COMPACT);
    }

    @Test
    void nullIsMeasuredNotInvented() {
        OptimizedPayload p = JDogoOptimizer.create().optimize(null);
        assertThat(p.content()).isEqualTo("null");
        assertThat(candidates(p.receipt())).allSatisfy(c -> assertThat((int) c.get("tokens")).isPositive());
    }

    @Test
    void sharedVectors() throws Exception {
        File file = new File("../spec/fixtures/optimizer_receipt_vectors.json");
        if (!file.exists()) file = new File("../../spec/fixtures/optimizer_receipt_vectors.json");
        if (!file.exists()) file = new File("spec/fixtures/optimizer_receipt_vectors.json");
        assertThat(file).exists();
        Map<String, Object> json = new ObjectMapper().readValue(file, new TypeReference<>() {});
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cases = (List<Map<String, Object>>) json.get("cases");
        assertThat(cases).hasSizeGreaterThan(10);

        JDogoOptimizer optimizer = JDogoOptimizer.create();
        for (Map<String, Object> c : cases) {
            String name = (String) c.get("name");
            Object data = c.get("data");
            OptimizedPayload p = optimizer.optimize(data);
            Map<String, Object> r = p.receipt();
            assertThat(DocCodec.encode(DocCodec.decode(p.content()))).as("round trip of " + name)
                    .isEqualTo(DocCodec.encode(data));
            assertThat(r.get("chosen")).as("chosen on " + name).isEqualTo(c.get("expected_chosen"));
            assertThat(r.get("reason")).as("reason on " + name).isEqualTo(c.get("expected_reason"));

            @SuppressWarnings("unchecked")
            Map<String, Integer> t = (Map<String, Integer>) c.get("tokens_o200k");
            assertThat(candidates(r)).extracting(x -> x.get("tokens")).as("tokens on " + name)
                    .containsExactly(t.get("jdogo"), t.get("json"));
            assertThat(r.get("instructionTokens")).as("instruction on " + name).isEqualTo(t.get("instruction"));
        }
    }
}
