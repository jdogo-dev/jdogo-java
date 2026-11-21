package com.jdogo.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.jdogo.ai.tokenizer.MeasurementMethod;
import com.jdogo.api.FormatMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class JDogoAITest {

    @Test
    public void testOptimizeTabularDataSavesTokens() {
        List<Map<String, Object>> users = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("id", i);
            u.put("name", "User_" + i);
            u.put("role", i % 2 == 0 ? "ENGINEER" : "ARCHITECT");
            u.put("active", true);
            u.put("score", 98.5);
            users.add(u);
        }

        OptimizationResult result = JDogoAI.optimize(users, OptimizationOptions.builder()
                .model("gpt-4o")
                .mode(OptimizationMode.AUTO)
                .build());

        assertEquals(FormatMode.COMPACT, result.selectedFormat());
        assertTrue(result.savesTokens(), "Should save tokens on 50 repetitive records");
        assertTrue(result.netTokenSavingsPercent() > 30.0, "Net savings should exceed 30% even including format instructions");
        assertEquals(MeasurementMethod.EXACT_BPE, result.measurementMethod());
        assertNotNull(result.encodedPayload());
    }

    @Test
    public void testTinyPayloadFallsBackToJsonInAutoMode() {
        // A single tiny scalar or record: format instructions overhead (approx 25 tokens) exceeds savings!
        Map<String, Object> single = Map.of("id", 1);

        OptimizationResult result = JDogoAI.optimize(single, OptimizationOptions.builder()
                .model("gpt-4o")
                .mode(OptimizationMode.AUTO)
                .build());

        // Because instruction overhead negates the savings on 1 tiny record, AUTO mode should pick JSON!
        assertEquals(FormatMode.JSON, result.selectedFormat());
        assertEquals(0, result.instructionOverheadTokens());
    }

    @Test
    public void testForceModes() {
        Map<String, Object> single = Map.of("id", 1, "status", "OK");

        OptimizationResult forcedJson = JDogoAI.optimize(single, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JSON)
                .build());
        assertEquals(FormatMode.JSON, forcedJson.selectedFormat());

        OptimizationResult forcedCompact = JDogoAI.optimize(single, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JDOGO)
                .build());
        assertEquals(FormatMode.COMPACT, forcedCompact.selectedFormat());
    }
}
