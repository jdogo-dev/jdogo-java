package com.jdogo.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * jdogo_compute never reports a wrong or incomplete answer as verified "passed": the cases of
 * {@code @jdogo/mcp-proxy} 4.2.0 ({@code tests/lens.test.js}, 4.1.2 block, and {@code tests/adaptive.test.js} 7g).
 */
class ComputeQueryTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JDogoMcpServer server = new JDogoMcpServer();

    private JsonNode compute(String json, String expr) throws Exception {
        Map<String, Object> req = Map.of("jsonrpc", "2.0", "id", 7, "method", "tools/call",
                "params", Map.of("name", "jdogo_compute", "arguments", Map.of("expression", expr, "json", json)));
        JsonNode res = mapper.readTree(server.handleMessage(mapper.writeValueAsString(req))).get("result");
        assertThat(res.has("isError")).as(res.toString()).isFalse();
        return mapper.readTree(res.get("content").get(0).get("text").asText());
    }

    @Test
    @DisplayName("Eleven 15-digit values: an exact total past 2^53, verified and complete")
    void exactTotalPast2pow53() throws Exception {
        String json = "[" + String.join(",", Collections.nCopies(11, "{\"v\":999999999999999}")) + "]";
        JsonNode r = compute(json, "sum(v)");
        assertThat(r.get("value").asText()).isEqualTo(BigInteger.valueOf(999999999999999L).multiply(BigInteger.valueOf(11)).toString());
        assertThat(r.get("verified").asText()).isEqualTo("passed");
        assertThat(r.get("complete").asBoolean()).isTrue();
        assertThat(r.get("matched_rows").asInt()).isEqualTo(11);
        assertThat(r.get("total_rows").asInt()).isEqualTo(11);
    }

    @Test
    @DisplayName("A long whole number is exact as a JSON number and added exactly when written as text")
    void longWholeNumbers() throws Exception {
        // Java reads 9007199254740993 exactly (a long), so it is a number like any other
        JsonNode asNumber = compute("[{\"v\":1},{\"v\":9007199254740993}]", "sum(v)");
        assertThat(asNumber.get("value").asText()).isEqualTo("9007199254740994");
        assertThat(asNumber.get("verified").asText()).isEqualTo("passed");
        assertThat(asNumber.get("complete").asBoolean()).isTrue();

        // written as text: added exactly, not left out
        JsonNode mixed = compute("[{\"v\":1},{\"v\":\"9007199254740993\"}]", "sum(v)");
        assertThat(mixed.get("value").asText()).isEqualTo("9007199254740994");
        assertThat(mixed.get("added_exactly_from_text").asInt()).isEqualTo(1);
        assertThat(mixed.get("matched_rows").asInt()).isEqualTo(2);
        assertThat(mixed.get("verified").asText()).isEqualTo("passed");
        assertThat(mixed.get("complete").asBoolean()).isTrue();

        // ... but an average cannot use it: the answer says it is incomplete
        JsonNode mixedAvg = compute("[{\"v\":1},{\"v\":\"9007199254740993\"}]", "avg(v)");
        assertThat(mixedAvg.get("value").asDouble()).isEqualTo(1.0);
        assertThat(mixedAvg.get("skipped_non_numeric").asInt()).isEqualTo(1);
        assertThat(mixedAvg.get("complete").asBoolean()).isFalse();
        assertThat(mixedAvg.get("verified").asText()).isEqualTo("incomplete: 1 value is not a number and was left out");
    }

    @Test
    @DisplayName("A real non-number is left out and reported, counted only where the filter matches")
    void nonNumbersLeftOut() throws Exception {
        JsonNode na = compute("[{\"v\":1,\"k\":\"a\"},{\"v\":\"N/A\",\"k\":\"a\"},{\"v\":5,\"k\":\"b\"},{\"v\":\"N/A\",\"k\":\"b\"}]",
                "sum(v) where k = \"a\"");
        assertThat(na.get("value").asDouble()).isEqualTo(1.0);
        assertThat(na.get("skipped_non_numeric").asInt()).isEqualTo(1);
        assertThat(na.get("complete").asBoolean()).isFalse();
        assertThat(na.get("verified").asText()).startsWith("incomplete:");

        // adaptive.test.js 7g: avg over dirty sensor values, the skipped count scoped to the where clause
        String sensors = "[{\"id\":1,\"zone\":\"A\",\"temp\":20},{\"id\":2,\"zone\":\"A\",\"temp\":\"N/A\"},"
                + "{\"id\":3,\"zone\":\"A\",\"temp\":null},{\"id\":4,\"zone\":\"A\",\"temp\":30},"
                + "{\"id\":5,\"zone\":\"B\",\"temp\":\"N/A\"},{\"id\":6,\"zone\":\"B\",\"temp\":\"ERR\"}]";
        JsonNode avg = compute(sensors, "avg(temp) where zone = \"A\"");
        assertThat(avg.get("value").asDouble()).isEqualTo(25.0);
        assertThat(avg.get("skipped_non_numeric").asInt()).isEqualTo(1);
        assertThat(avg.get("complete").asBoolean()).isFalse();

        // a code written as text ("00042") is not a long number: left out and reported, not added
        JsonNode code = compute("[{\"v\":1},{\"v\":\"00042\"}]", "sum(v)");
        assertThat(code.get("value").asDouble()).isEqualTo(1.0);
        assertThat(code.get("complete").asBoolean()).isFalse();
        assertThat(code.has("added_exactly_from_text")).isFalse();
    }

    @Test
    @DisplayName("More than 10,000 skipped rows with a filter: only those it matches are counted, none is added")
    void manySkippedRows() throws Exception {
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < 12000; i++) rows.add("{\"v\":\"12345678901234567\",\"k\":\"" + (i < 5 ? "a" : "b") + "\"}");
        rows.add("{\"v\":3,\"k\":\"a\"}");
        JsonNode big = compute("[" + String.join(",", rows) + "]", "sum(v) where k = \"a\"");
        assertThat(big.get("value").asDouble()).isEqualTo(3.0);
        assertThat(big.get("skipped_non_numeric").asInt()).isEqualTo(5);
        assertThat(big.get("complete").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("Out-of-range numbers stay text as written, never Infinity or 0 in a total")
    void outOfRangeStaysText() throws Exception {
        assertThat(ComputeQuery.readJson("[1e400,1e-400,-1E+999,0.0,0e5,1.25,12345678901234567890]"))
                .isEqualTo(List.of("1e400", "1e-400", "-1E+999", 0.0, 0.0, 1.25, new BigInteger("12345678901234567890")));

        JsonNode huge = compute("[{\"v\":1},{\"v\":1e400}]", "sum(v)");
        assertThat(huge.get("value").asDouble()).isEqualTo(1.0);
        assertThat(huge.get("complete").asBoolean()).isFalse();
        assertThat(huge.get("verified").asText()).startsWith("incomplete:");

        JsonNode tiny = compute("[{\"v\":1e-400},{\"v\":2}]", "sum(v)");
        assertThat(tiny.get("value").asDouble()).isEqualTo(2.0);
        assertThat(tiny.get("complete").asBoolean()).isFalse();
        assertThat(tiny.get("verified").asText()).startsWith("incomplete:");

        JsonNode max = compute("[{\"v\":1},{\"v\":1e400}]", "max(v)");
        assertThat(max.get("value").asDouble()).isEqualTo(1.0);
        assertThat(max.get("complete").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("A clean table still passes, and errors stay errors")
    void cleanTablePasses() throws Exception {
        JsonNode clean = compute("[{\"v\":0.1},{\"v\":0.2}]", "sum(v)");
        assertThat(clean.get("value").asDouble()).isEqualTo(0.3);
        assertThat(clean.get("verified").asText()).isEqualTo("passed");
        assertThat(clean.get("complete").asBoolean()).isTrue();

        JsonNode count = compute("[{\"s\":\"open\"},{\"s\":\"done\"},{\"s\":\"open\"}]", "count where s = \"open\"");
        assertThat(count.get("value").asDouble()).isEqualTo(2.0);
        assertThat(count.get("verified").asText()).isEqualTo("passed");
        assertThat(count.get("complete").asBoolean()).isTrue();

        // every value is text: nothing to compute over, so the error is kept
        JsonNode allText = compute("[{\"v\":\"N/A\"}]", "sum(v)");
        assertThat(allText.get("ok").asBoolean()).isFalse();
        assertThat(allText.get("error").asText()).contains("Non-numeric");
        assertThat(allText.has("verified")).isFalse();
    }

    @Test
    @DisplayName("qualifyVerification: only a passed check over incomplete input changes")
    void qualify() {
        assertThat(ComputeQuery.qualifyVerification("passed", List.of())).isEqualTo("passed");
        assertThat(ComputeQuery.qualifyVerification("passed", List.of("a", "b"))).isEqualTo("incomplete: a; b");
        assertThat(ComputeQuery.qualifyVerification("mismatch: x", List.of("a"))).isEqualTo("mismatch: x");
        assertThat(ComputeQuery.exactInteger(BigInteger.valueOf(9007199254740991L))).isEqualTo(9007199254740991L);
        assertThat(ComputeQuery.exactInteger(BigInteger.valueOf(9007199254740992L))).isEqualTo("9007199254740992");
    }
}
