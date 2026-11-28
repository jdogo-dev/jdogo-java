package com.jdogo.ai.optimizer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

public class OptimizerReceiptTest {

    @Test
    public void testBasicReceipt() {
        JDogoOptimizer optimizer = JDogoOptimizer.create();
        List<Map<String, Object>> data = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", i);
            row.put("name", "item_" + i);
            data.add(row);
        }

        OptimizedPayload payload = optimizer.optimize(data);
        assertThat(payload).isNotNull();
        assertThat(payload.content()).isNotEmpty();

        Map<String, Object> receipt = payload.receipt();
        assertThat(receipt).isNotNull();
        assertThat(receipt.get("chosen")).isEqualTo("jdogo");
        assertThat(receipt.get("reason")).isEqualTo("fewest tokens");
        assertThat((String) receipt.get("tokenizer")).contains("measured");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) receipt.get("candidates");
        assertThat(candidates).hasSize(3);

        assertThat(receipt.get("instructionTokens")).isEqualTo(41);
        assertThat(((Number) receipt.get("savedTokens")).intValue()).isGreaterThan(0);
        assertThat(((Number) receipt.get("savedPercent")).doubleValue()).isGreaterThan(0.0);
        assertThat(receipt.get("fallback")).isNull();
    }

    @Test
    public void testVectors() throws Exception {
        File file = new File("../../optimizer_receipt_vectors.json");
        if (!file.exists()) {
            file = new File("../optimizer_receipt_vectors.json");
        }
        if (!file.exists()) {
            file = new File("optimizer_receipt_vectors.json");
        }
        assertThat(file.exists()).isTrue();

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> json = mapper.readValue(file, new TypeReference<>() {});
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cases = (List<Map<String, Object>>) json.get("cases");
        assertThat(cases).isNotEmpty();

        JDogoOptimizer optimizer = JDogoOptimizer.create();

        for (Map<String, Object> c : cases) {
            String name = (String) c.get("name");
            Object data = c.get("data");
            String expChosen = (String) c.get("expected_chosen");
            String expReason = (String) c.get("expected_reason");

            OptimizedPayload result = optimizer.optimize(data);
            Map<String, Object> receipt = result.receipt();
            assertThat(receipt).as("receipt for " + name).isNotNull();
            assertThat((String) receipt.get("chosen")).as("chosen on " + name).isEqualTo(expChosen);
            assertThat((String) receipt.get("reason")).as("reason on " + name).isEqualTo(expReason);
        }
    }
}
