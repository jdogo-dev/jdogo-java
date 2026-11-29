package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class McpProxyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private McpProxy.ProxyState createState(int minChars, Set<String> exclude, boolean dryRun) {
        McpProxy.ProxyConfig config = new McpProxy.ProxyConfig(
                minChars,
                exclude != null ? exclude : Collections.emptySet(),
                EncodingType.O200K_BASE,
                "o200k_base",
                true,
                dryRun,
                Collections.emptyList()
        );
        return new McpProxy.ProxyState(config);
    }

    private String clientToolCall(Object id, String toolName) {
        String idStr = (id instanceof Number) ? id.toString() : "\"" + id + "\"";
        return "{\"jsonrpc\":\"2.0\",\"id\":" + idStr + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + toolName + "\",\"arguments\":{}}}";
    }

    private String serverToolResult(Object id, String text) {
        String idStr = (id instanceof Number) ? id.toString() : "\"" + id + "\"";
        try {
            String textEscaped = MAPPER.writeValueAsString(text);
            return "{\"jsonrpc\":\"2.0\",\"id\":" + idStr + ",\"result\":{\"content\":[{\"type\":\"text\",\"text\":" + textEscaped + "}]}}";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void testLargeArrayOfUniformRowsIsRewrittenAndLossless() throws Exception {
        McpProxy.ProxyState state = createState(100, Collections.emptySet(), false);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            rows.add(Map.of("id", i, "name", "User_" + i, "active", true, "score", 95.5 + i));
        }
        String jsonText = MAPPER.writeValueAsString(rows);

        McpProxy.trackClientLine(state, clientToolCall(1, "query_users"));
        String respLine = serverToolResult(1, jsonText);

        String rewrittenLine = McpProxy.rewriteServerLine(state, respLine);
        assertThat(rewrittenLine).isNotEqualTo(respLine);

        JsonNode root = MAPPER.readTree(rewrittenLine);
        JsonNode block = root.get("result").get("content").get(0);
        assertThat(block.get("type").asText()).isEqualTo("text");

        // Verify _meta.jdogo presence and correctness
        JsonNode jdogoMeta = block.get("_meta").get("jdogo");
        assertThat(jdogoMeta).isNotNull();
        long jsonTok = jdogoMeta.get("jsonTokens").asLong();
        long jdogoTok = jdogoMeta.get("jdogoTokens").asLong();
        long instrTok = jdogoMeta.get("instructionTokens").asLong();
        long savedTok = jdogoMeta.get("savedTokens").asLong();
        assertThat(savedTok).isEqualTo(jsonTok - jdogoTok - instrTok);
        assertThat(savedTok).isGreaterThan(0);
        assertThat(jdogoMeta.get("tokenizer").asText()).isEqualTo("o200k_base");

        // Decode JDogo part (after the instruction line) and verify exact equality
        String text = block.get("text").asText();
        int nl = text.indexOf('\n');
        assertThat(nl).isGreaterThan(0);
        String jdogoData = text.substring(nl + 1);

        Object decoded = DocCodec.decode(jdogoData);
        String decodedJson = MAPPER.writeValueAsString(decoded);
        assertThat(decodedJson).isEqualTo(jsonText);
    }

    @Test
    void testHardCasesRoundTripExactlyOrLeftUnchanged() throws Exception {
        // 1. Rows with different keys
        List<Map<String, Object>> differentKeys = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            differentKeys.add(Map.of("a", i));
            differentKeys.add(Map.of("b", i * 2, "c", "text_" + i));
            differentKeys.add(Map.of("a", i * 3, "d", List.of(1, 2)));
        }
        checkHardCaseRoundTrip(differentKeys, "different_keys");

        // 2. Nested objects and lists
        List<Map<String, Object>> nested = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            nested.add(Map.of(
                    "id", 100 + i,
                    "user", Map.of("name", "Alice_" + i, "roles", List.of("admin", "editor")),
                    "tags", List.of("ops", "prod")
            ));
        }
        checkHardCaseRoundTrip(nested, "nested_objects");

        // 3. Strings that look like numbers or booleans ("007", "true", "null")
        List<Map<String, Object>> ambiguousStrings = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            ambiguousStrings.add(Map.of(
                    "agent_id", "007",
                    "status_str", "true",
                    "empty_str", "null",
                    "float_str", "12.34"
            ));
        }
        checkHardCaseRoundTrip(ambiguousStrings, "ambiguous_strings");

        // 4. Unicode and emoji
        List<Map<String, Object>> unicodeRows = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            unicodeRows.add(Map.of(
                    "city", "München 🥨",
                    "greeting", "こんにちは世界",
                    "symbols", "α, β, γ",
                    "flag", "🇩🇪"
            ));
        }
        checkHardCaseRoundTrip(unicodeRows, "unicode_emoji");

        // 5. Field named @end
        List<Map<String, Object>> atEndField = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            atEndField.add(Map.of("id", i, "task", "job_" + i, "@end", "2026-11-29T12:00:00Z"));
        }
        checkHardCaseRoundTrip(atEndField, "at_end_field");
    }

    private void checkHardCaseRoundTrip(Object value, String toolName) throws Exception {
        McpProxy.ProxyState state = createState(100, Collections.emptySet(), false);
        String jsonText = MAPPER.writeValueAsString(value);

        McpProxy.trackClientLine(state, clientToolCall(1, toolName));
        String respLine = serverToolResult(1, jsonText);

        String rewrittenLine = McpProxy.rewriteServerLine(state, respLine);
        if (rewrittenLine.equals(respLine)) {
            // Left unchanged is valid if instruction overhead exceeds savings
            return;
        }

        // If rewritten, decoding the JDogo data must produce exact original JSON
        JsonNode root = MAPPER.readTree(rewrittenLine);
        String text = root.get("result").get("content").get(0).get("text").asText();
        int nl = text.indexOf('\n');
        assertThat(nl).isGreaterThan(0);
        String jdogoPart = text.substring(nl + 1);

        Object decoded = DocCodec.decode(jdogoPart);
        String decodedJson = MAPPER.writeValueAsString(decoded);
        assertThat(decodedJson).isEqualTo(jsonText);
    }

    @Test
    void testSmallJsonUnderMinCharsIsLeftByteForByte() {
        McpProxy.ProxyState state = createState(400, Collections.emptySet(), false);
        String smallJson = "[{\"id\":1,\"name\":\"A\"}]"; // ~23 chars < 400

        McpProxy.trackClientLine(state, clientToolCall(1, "small_tool"));
        String respLine = serverToolResult(1, smallJson);

        String outLine = McpProxy.rewriteServerLine(state, respLine);
        assertThat(outLine).isSameAs(respLine);
    }

    @Test
    void testJsonWhereInstructionCostsMoreThanSavingsIsLeftByteForByte() {
        // 2 rows: savings on data are tiny, instruction overhead (~41 tokens) makes net negative
        McpProxy.ProxyState state = createState(10, Collections.emptySet(), false);
        String smallJson = "[{\"id\":1,\"name\":\"Alice\"},{\"id\":2,\"name\":\"Bob\"}]";

        McpProxy.trackClientLine(state, clientToolCall(1, "tiny_tool"));
        String respLine = serverToolResult(1, smallJson);

        String outLine = McpProxy.rewriteServerLine(state, respLine);
        assertThat(outLine).isSameAs(respLine);
    }

    @Test
    void testScalarJsonIsLeftByteForByte() {
        McpProxy.ProxyState state = createState(10, Collections.emptySet(), false);

        for (String scalar : List.of("42", "true", "\"hello\"", "null")) {
            McpProxy.trackClientLine(state, clientToolCall(1, "scalar_tool"));
            String respLine = serverToolResult(1, scalar);
            String outLine = McpProxy.rewriteServerLine(state, respLine);
            assertThat(outLine).isSameAs(respLine);
        }
    }

    @Test
    void testUntouchedByteForByteConditions() throws Exception {
        McpProxy.ProxyState state = createState(10, Set.of("excluded_tool"), false);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) rows.add(Map.of("id", i, "name", "U" + i));
        String largeJson = MAPPER.writeValueAsString(rows);

        // 1. isError: true
        McpProxy.trackClientLine(state, clientToolCall(1, "err_tool"));
        String isErrorLine = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":"
                + MAPPER.writeValueAsString(largeJson) + "}]}}";
        assertThat(McpProxy.rewriteServerLine(state, isErrorLine)).isSameAs(isErrorLine);

        // 2. error response
        McpProxy.trackClientLine(state, clientToolCall(2, "err_tool"));
        String errorRespLine = "{\"jsonrpc\":\"2.0\",\"id\":2,\"error\":{\"code\":-32603,\"message\":\"Failed\"}}";
        assertThat(McpProxy.rewriteServerLine(state, errorRespLine)).isSameAs(errorRespLine);

        // 3. excluded tool
        McpProxy.trackClientLine(state, clientToolCall(3, "excluded_tool"));
        String excludedRespLine = serverToolResult(3, largeJson);
        assertThat(McpProxy.rewriteServerLine(state, excludedRespLine)).isSameAs(excludedRespLine);

        // 4. response to method other than tools/call (id was not tracked)
        String otherMethodResp = "{\"jsonrpc\":\"2.0\",\"id\":999,\"result\":{\"tools\":[]}}";
        assertThat(McpProxy.rewriteServerLine(state, otherMethodResp)).isSameAs(otherMethodResp);

        // 5. non-JSON text in content block
        McpProxy.trackClientLine(state, clientToolCall(4, "plain_tool"));
        String plainText = "This is a plain english paragraph without any JSON formatting repeated many times to exceed minChars.".repeat(10);
        String plainRespLine = serverToolResult(4, plainText);
        assertThat(McpProxy.rewriteServerLine(state, plainRespLine)).isSameAs(plainRespLine);

        // 6. line that is not JSON at all
        String notJson = "SOME RAW PROTOCOL LOG OR GARBAGE";
        assertThat(McpProxy.rewriteServerLine(state, notJson)).isSameAs(notJson);
    }

    @Test
    void testStructuredContentAndExistingMetaPreserved() throws Exception {
        McpProxy.ProxyState state = createState(50, Collections.emptySet(), false);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) rows.add(Map.of("id", i, "val", "item_" + i));
        String largeJson = MAPPER.writeValueAsString(rows);

        McpProxy.trackClientLine(state, clientToolCall(10, "structured_tool"));
        String line = "{\"jsonrpc\":\"2.0\",\"id\":10,\"result\":{"
                + "\"content\":[{\"type\":\"text\",\"text\":" + MAPPER.writeValueAsString(largeJson)
                + ",\"_meta\":{\"customSource\":\"db_prod\"}},"
                + "{\"type\":\"image\",\"data\":\"base64data\",\"mimeType\":\"image/png\"}],"
                + "\"structuredContent\":{\"records\":50,\"status\":\"ok\"}}}";

        String rewritten = McpProxy.rewriteServerLine(state, line);
        assertThat(rewritten).isNotEqualTo(line);

        JsonNode root = MAPPER.readTree(rewritten);
        // structuredContent untouched
        assertThat(root.get("result").get("structuredContent").get("records").asInt()).isEqualTo(50);
        assertThat(root.get("result").get("structuredContent").get("status").asText()).isEqualTo("ok");

        // block 1 (image) untouched
        JsonNode imgBlock = root.get("result").get("content").get(1);
        assertThat(imgBlock.get("type").asText()).isEqualTo("image");
        assertThat(imgBlock.get("data").asText()).isEqualTo("base64data");

        // block 0 (text): custom _meta key preserved alongside jdogo meta
        JsonNode textBlock = root.get("result").get("content").get(0);
        assertThat(textBlock.get("_meta").get("customSource").asText()).isEqualTo("db_prod");
        assertThat(textBlock.get("_meta").has("jdogo")).isTrue();
    }

    @Test
    void testStringAndNumericIdsMatchCorrectly() throws Exception {
        McpProxy.ProxyState state = createState(50, Collections.emptySet(), false);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) rows.add(Map.of("id", i, "v", "test_" + i));
        String json = MAPPER.writeValueAsString(rows);

        // Numeric ID 42
        McpProxy.trackClientLine(state, clientToolCall(42, "num_tool"));
        String numResp = serverToolResult(42, json);
        String rewrittenNum = McpProxy.rewriteServerLine(state, numResp);
        assertThat(rewrittenNum).isNotEqualTo(numResp);

        // String ID "req-uuid-99"
        McpProxy.trackClientLine(state, clientToolCall("req-uuid-99", "str_tool"));
        String strResp = serverToolResult("req-uuid-99", json);
        String rewrittenStr = McpProxy.rewriteServerLine(state, strResp);
        assertThat(rewrittenStr).isNotEqualTo(strResp);

        // Untracked ID
        String untrackedResp = serverToolResult("never-requested", json);
        assertThat(McpProxy.rewriteServerLine(state, untrackedResp)).isSameAs(untrackedResp);
    }

    @Test
    void testDryRunForwardsUnchangedAndStillCounts() throws Exception {
        McpProxy.ProxyState state = createState(50, Collections.emptySet(), true);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) rows.add(Map.of("id", i, "v", "test_" + i));
        String json = MAPPER.writeValueAsString(rows);

        McpProxy.trackClientLine(state, clientToolCall(1, "dry_tool"));
        String resp = serverToolResult(1, json);

        String output = McpProxy.rewriteServerLine(state, resp);
        // Forwards unchanged
        assertThat(output).isSameAs(resp);

        // But counts in toolStats
        McpProxy.ToolStats stats = state.toolStats().get("dry_tool");
        assertThat(stats).isNotNull();
        assertThat(stats.calls()).isEqualTo(1);
        assertThat(stats.rewrittenBlocks()).isEqualTo(1);
        assertThat(stats.savedTokens()).isGreaterThan(0);

        // Check report formatting
        ByteArrayOutputStream errBaos = new ByteArrayOutputStream();
        McpProxy.printReport(state, new PrintStream(errBaos, true, StandardCharsets.UTF_8));
        String report = errBaos.toString(StandardCharsets.UTF_8);
        assertThat(report).contains("=== JDogo MCP Proxy Report ===");
        assertThat(report).contains("dry_tool");
        assertThat(report).contains("Total");
    }

    @Test
    void testCliArgParsing() {
        ByteArrayOutputStream errBaos = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBaos, true, StandardCharsets.UTF_8);

        // Missing separator
        assertThat(McpProxy.parseArgs(new String[]{"--min-chars", "500"}, err)).isNull();

        // Valid args
        String[] args = new String[]{
                "--min-chars", "300",
                "--exclude", "toolA,toolB",
                "--encoding", "cl100k_base",
                "--report",
                "--dry-run",
                "--",
                "python3", "server.py", "--port", "9000"
        };
        McpProxy.ProxyConfig config = McpProxy.parseArgs(args, err);
        assertThat(config).isNotNull();
        assertThat(config.minChars()).isEqualTo(300);
        assertThat(config.exclude()).containsExactlyInAnyOrder("toolA", "toolB");
        assertThat(config.encoding()).isEqualTo(EncodingType.CL100K_BASE);
        assertThat(config.encodingName()).isEqualTo("cl100k_base");
        assertThat(config.report()).isTrue();
        assertThat(config.dryRun()).isTrue();
        assertThat(config.serverCommand()).containsExactly("python3", "server.py", "--port", "9000");
    }
}
