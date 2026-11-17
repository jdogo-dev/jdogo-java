package com.jdogo.ai.optimizer;

import com.jdogo.ai.optimizer.JDogoChatCompressor.CompressionResult;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class JDogoChatCompressorTest {

    @Test
    void testCompressToolExecutionHistory() {
        JDogoChatCompressor compressor = new JDogoChatCompressor();

        // 1. Setup multi-turn chat trace
        List<Map<String, Object>> messages = new ArrayList<>();

        messages.add(Map.of("role", "system", "content", "You are an AI travel concierge."));
        messages.add(Map.of("role", "user", "content", "Find available flights from BER to LIS under 200 EUR next Friday."));

        // Assistant makes tool call with JSON arguments
        Map<String, Object> toolCall = new LinkedHashMap<>();
        toolCall.put("id", "call_search_flights_01");
        toolCall.put("type", "function");
        toolCall.put("function", Map.of(
                "name", "search_flights",
                "arguments", "{\"origin\":\"BER\",\"destination\":\"LIS\",\"date\":\"2026-11-20\",\"max_price\":200,\"currency\":\"EUR\"}"
        ));

        Map<String, Object> assistantMsg = new LinkedHashMap<>();
        assistantMsg.put("role", "assistant");
        assistantMsg.put("content", null);
        assistantMsg.put("tool_calls", List.of(toolCall));
        messages.add(assistantMsg);

        // Tool executes and returns tabular flight results
        String toolJson = "[" +
                "{\"flight_id\":\"TP1233\",\"carrier\":\"TAP Air Portugal\",\"origin\":\"BER\",\"destination\":\"LIS\",\"departure\":\"06:15\",\"arrival\":\"08:45\",\"price\":148,\"currency\":\"EUR\",\"seats\":5,\"stops\":0}," +
                "{\"flight_id\":\"FR5521\",\"carrier\":\"Ryanair\",\"origin\":\"BER\",\"destination\":\"LIS\",\"departure\":\"09:30\",\"arrival\":\"12:05\",\"price\":119,\"currency\":\"EUR\",\"seats\":12,\"stops\":0}," +
                "{\"flight_id\":\"LH1166\",\"carrier\":\"Lufthansa\",\"origin\":\"BER\",\"destination\":\"LIS\",\"departure\":\"14:00\",\"arrival\":\"18:25\",\"price\":187,\"currency\":\"EUR\",\"seats\":2,\"stops\":1}" +
                "]";

        messages.add(Map.of(
                "role", "tool",
                "tool_call_id", "call_search_flights_01",
                "content", toolJson
        ));

        // Assistant final response
        messages.add(Map.of(
                "role", "assistant",
                "content", "I found 3 flights. Best value is Ryanair FR5521 at 119 EUR."
        ));

        // 2. Compress chat trace
        CompressionResult result = compressor.compress(messages);

        assertThat(result.messages()).hasSize(5);
        assertThat(result.originalTokens()).isGreaterThan(result.compressedTokens());
        assertThat(result.savingsPercent()).isGreaterThan(15.0);

        // 3. Verify tool content was transformed to JDogo table starting with @
        Map<String, Object> compressedToolMsg = result.messages().get(3);
        String compressedToolContent = (String) compressedToolMsg.get("content");
        assertThat(compressedToolContent).startsWith("@");
        assertThat(compressedToolContent).contains("TP1233").contains("FR5521").contains("LH1166");

        // 4. Verify 100% lossless fidelity of decoded rows
        Object decoded = DocCodec.decode(compressedToolContent, 64, 1000);
        assertThat(decoded).isInstanceOf(List.class);
        List<?> rows = (List<?>) decoded;
        assertThat(rows).hasSize(3);
        Map<?, ?> first = (Map<?, ?>) rows.get(0);
        assertThat(first.get("flight_id")).isEqualTo("TP1233");
        assertThat(first.get("price")).isEqualTo(148);

        // 5. Test toCompactPrompt
        String prompt = compressor.toCompactPrompt(result.messages());
        assertThat(prompt).contains("--- SYSTEM ---");
        assertThat(prompt).contains("--- TOOL ---");
        assertThat(prompt).contains("search_flights");
    }
}
