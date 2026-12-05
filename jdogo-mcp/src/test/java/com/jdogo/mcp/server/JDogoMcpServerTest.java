package com.jdogo.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.context.core.ContextSnapshot;
import com.jdogo.context.store.InMemoryContextStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JDogoMcpServerTest {

    private JDogoMcpServer server;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        server = new JDogoMcpServer(new InMemoryContextStore());
        mapper = new ObjectMapper();
    }

    @Test
    @DisplayName("Handles MCP initialize request returning server capabilities")
    void testInitialize() throws Exception {
        String req = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05"}}
                """;
        String resp = server.handleMessage(req);
        JsonNode node = mapper.readTree(resp);

        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("id").asInt()).isEqualTo(1);
        assertThat(node.get("result").get("serverInfo").get("name").asText()).isEqualTo("jdogo-mcp-server");
        assertThat(node.get("result").get("serverInfo").get("version").asText()).isEqualTo(com.jdogo.JDogo.version());
        assertThat(node.get("result").get("capabilities").has("tools")).isTrue();
        assertThat(node.get("result").get("capabilities").has("resources")).isTrue();
    }

    @Test
    @DisplayName("Lists and reads context snapshot resources")
    void testResourcesListAndRead() throws Exception {
        // Save a context into server store
        ContextSnapshot snapshot = new ContextSnapshot("agent-ctx-1", "default", 1L, System.currentTimeMillis(), Map.of("key", "val123"));
        server.getContextStore().save(snapshot);

        // 1. List resources
        String listReq = """
                {"jsonrpc":"2.0","id":2,"method":"resources/list"}
                """;
        String listResp = server.handleMessage(listReq);
        JsonNode listNode = mapper.readTree(listResp);
        JsonNode resources = listNode.get("result").get("resources");
        assertThat(resources.isArray()).isTrue();
        assertThat(resources.size()).isGreaterThanOrEqualTo(1);
        assertThat(resources.get(0).get("uri").asText()).isEqualTo("jdogo://context/default/agent-ctx-1");

        // 2. Read resource
        String readReq = """
                {"jsonrpc":"2.0","id":3,"method":"resources/read","params":{"uri":"jdogo://context/default/agent-ctx-1"}}
                """;
        String readResp = server.handleMessage(readReq);
        JsonNode readNode = mapper.readTree(readResp);
        JsonNode contents = readNode.get("result").get("contents");
        assertThat(contents.get(0).get("text").asText()).contains("agent-ctx-1");
    }

    @Test
    @DisplayName("Lists all available MCP tools")
    void testToolsList() throws Exception {
        String req = """
                {"jsonrpc":"2.0","id":4,"method":"tools/list"}
                """;
        String resp = server.handleMessage(req);
        JsonNode node = mapper.readTree(resp);
        JsonNode tools = node.get("result").get("tools");

        assertThat(tools.isArray()).isTrue();
        assertThat(tools.size()).isEqualTo(8);
        assertThat(tools.toString()).contains("jdogo_diff", "jdogo_patch", "jdogo_compress", "jdogo_tokens",
                "jdogo_decode", "jdogo_prompt", "jdogo_schema_card", "jdogo_compute");
    }

    @Test
    @DisplayName("Executes tool calls for diff, patch, compress, and tokens")
    void testToolsCallLifecycle() throws Exception {
        ContextSnapshot base = new ContextSnapshot("task-ctx", "default", 1L, System.currentTimeMillis(), Map.of("status", "OPEN", "priority", "LOW"));
        String baseWire = base.toWireFormat();

        // 1. Call jdogo_diff
        String diffReq = String.format("""
                {
                  "jsonrpc": "2.0",
                  "id": 5,
                  "method": "tools/call",
                  "params": {
                    "name": "jdogo_diff",
                    "arguments": {
                      "base_snapshot": %s,
                      "target_json": "{\\"status\\":\\"IN_PROGRESS\\",\\"priority\\":\\"HIGH\\"}"
                    }
                  }
                }
                """, mapper.writeValueAsString(baseWire));

        String diffResp = server.handleMessage(diffReq);
        JsonNode diffNode = mapper.readTree(diffResp);
        String diffText = diffNode.get("result").get("content").get(0).get("text").asText();
        assertThat(diffText).contains("!JDOGO/2 @mode DELTA");
        assertThat(diffText).contains("IN_PROGRESS");

        // 2. Call jdogo_compress
        String compReq = """
                {
                  "jsonrpc": "2.0",
                  "id": 6,
                  "method": "tools/call",
                  "params": {
                    "name": "jdogo_compress",
                    "arguments": {
                      "json": "[{\\"id\\":1,\\"name\\":\\"Alice\\"},{\\"id\\":2,\\"name\\":\\"Bob\\"}]"
                    }
                  }
                }
                """;
        String compResp = server.handleMessage(compReq);
        JsonNode compNode = mapper.readTree(compResp);
        String compText = compNode.get("result").get("content").get(0).get("text").asText();
        assertThat(compText).contains("1,Alice");
        // Two rows: still JDogo, as the tool promises, but the footer says JSON is cheaper.
        assertThat(compText).contains("# Tokens (o200k_base): JDogo").contains("JSON is cheaper for data this small");

        // 3. Call jdogo_tokens
        String tokenReq = """
                {
                  "jsonrpc": "2.0",
                  "id": 7,
                  "method": "tools/call",
                  "params": {
                    "name": "jdogo_tokens",
                    "arguments": {
                      "text": "Hello world, measuring JDogo token reduction",
                      "encoding": "o200k_base"
                    }
                  }
                }
                """;
        String tokenResp = server.handleMessage(tokenReq);
        JsonNode tokenNode = mapper.readTree(tokenResp);
        int tokenCount = Integer.parseInt(tokenNode.get("result").get("content").get(0).get("text").asText());
        assertThat(tokenCount).isGreaterThan(0);
    }

    private String call(String tool, Map<String, String> arguments) throws Exception {
        Map<String, Object> req = Map.of("jsonrpc", "2.0", "id", 42, "method", "tools/call",
                "params", Map.of("name", tool, "arguments", arguments));
        JsonNode node = mapper.readTree(server.handleMessage(mapper.writeValueAsString(req)));
        return node.get("result").get("content").get(0).get("text").asText();
    }

    @Test
    @DisplayName("Agents get exact answers, schema cards, prompts and decoded data over MCP")
    void testAnswerTools() throws Exception {
        String rows = "[{\"city\":\"Cairo\",\"qty\":3,\"open\":true},{\"city\":\"Lima\",\"qty\":5,\"open\":false},"
                + "{\"city\":\"Cairo\",\"qty\":8,\"open\":true}]";
        JsonNode sum = mapper.readTree(call("jdogo_compute", Map.of("expression", "sum(qty) where city = \"Cairo\"", "json", rows)));
        assertThat(sum.get("ok").asBoolean()).isTrue();
        assertThat(sum.get("value").asDouble()).isEqualTo(11.0);
        JsonNode bad = mapper.readTree(call("jdogo_compute", Map.of("expression", "sum(nope)", "json", rows)));
        assertThat(bad.get("ok").asBoolean()).isFalse();
        assertThat(call("jdogo_schema_card", Map.of("json", rows))).contains("Table: 3 rows").contains("city");
        assertThat(call("jdogo_prompt", Map.of("question", "Which cities are open?", "json", rows)))
                .contains("@city,qty,open").contains("Question: Which cities are open?");
        String compact = call("jdogo_compress", Map.of("json", rows));
        String doc = compact.substring(0, compact.indexOf("\n#"));
        assertThat(mapper.readTree(call("jdogo_decode", Map.of("jdogo", doc)))).isEqualTo(mapper.readTree(rows));
    }

    private JsonNode raw(String tool, Object arguments) throws Exception {
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("name", tool);
        if (arguments != null) params.put("arguments", arguments);
        Map<String, Object> req = Map.of("jsonrpc", "2.0", "id", 7, "method", "tools/call", "params", params);
        return mapper.readTree(server.handleMessage(mapper.writeValueAsString(req)));
    }

    @Test
    @DisplayName("Bad calls say what is wrong instead of returning an internal error")
    void testClearErrors() throws Exception {
        JsonNode missing = raw("jdogo_diff", Map.of("base_snapshot", "x"));
        assertThat(missing.get("error").get("code").asInt()).isEqualTo(-32602);
        assertThat(missing.get("error").get("message").asText()).contains("'target_json'").contains("jdogo_diff");

        JsonNode noArgs = raw("jdogo_compute", null);
        assertThat(noArgs.get("error").get("message").asText()).contains("Missing required argument");

        JsonNode wrongType = raw("jdogo_tokens", Map.of("text", 5));
        assertThat(wrongType.get("error").get("message").asText()).contains("must be a string");

        JsonNode unknown = raw("jdogo_nope", Map.of());
        assertThat(unknown.get("error").get("code").asInt()).isEqualTo(-32602);

        // The tool ran and failed: a result with isError, so the agent can read why and retry
        JsonNode failed = raw("jdogo_compress", Map.of("json", "{not json"));
        assertThat(failed.get("result").get("isError").asBoolean()).isTrue();
        assertThat(failed.get("result").get("content").get(0).get("text").asText()).startsWith("Error in jdogo_compress");
    }

    @Test
    @DisplayName("Negotiates protocol version during initialize (2025-06-18, 2025-03-26, 2024-11-05, and fallback)")
    void testProtocolVersionNegotiation() throws Exception {
        // Supported 2025-06-18
        String init2025 = server.handleMessage("""
                {"jsonrpc":"2.0","id":10,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}
                """);
        JsonNode res2025 = mapper.readTree(init2025);
        assertThat(res2025.get("result").get("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(server.supportsStructuredContent()).isTrue();

        // Supported 2025-03-26
        String initMar = server.handleMessage("""
                {"jsonrpc":"2.0","id":11,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}
                """);
        JsonNode resMar = mapper.readTree(initMar);
        assertThat(resMar.get("result").get("protocolVersion").asText()).isEqualTo("2025-03-26");
        assertThat(server.supportsStructuredContent()).isFalse();

        // Supported 2024-11-05
        String init2024 = server.handleMessage("""
                {"jsonrpc":"2.0","id":12,"method":"initialize","params":{"protocolVersion":"2024-11-05"}}
                """);
        JsonNode res2024 = mapper.readTree(init2024);
        assertThat(res2024.get("result").get("protocolVersion").asText()).isEqualTo("2024-11-05");
        assertThat(server.supportsStructuredContent()).isFalse();

        // Unsupported version falls back to 2025-06-18
        String initOther = server.handleMessage("""
                {"jsonrpc":"2.0","id":13,"method":"initialize","params":{"protocolVersion":"unknown-v99"}}
                """);
        JsonNode resOther = mapper.readTree(initOther);
        assertThat(resOther.get("result").get("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(server.supportsStructuredContent()).isTrue();
    }

    @Test
    @DisplayName("outputSchema in tools/list sent only for 2025-06-18 or newer")
    void testToolsListOutputSchemaNegotiation() throws Exception {
        // 1. With 2024-11-05, no outputSchema anywhere
        server.setProtocolVersion("2024-11-05");
        JsonNode list2024 = mapper.readTree(server.handleMessage("""
                {"jsonrpc":"2.0","id":20,"method":"tools/list"}
                """));
        JsonNode tools2024 = list2024.get("result").get("tools");
        for (JsonNode t : tools2024) {
            assertThat(t.has("outputSchema")).isFalse();
        }

        // 2. With 2025-06-18, outputSchema is present on jdogo_decode and jdogo_compute
        server.setProtocolVersion("2025-06-18");
        JsonNode list2025 = mapper.readTree(server.handleMessage("""
                {"jsonrpc":"2.0","id":21,"method":"tools/list"}
                """));
        JsonNode tools2025 = list2025.get("result").get("tools");
        JsonNode decodeTool = null;
        JsonNode computeTool = null;
        for (JsonNode t : tools2025) {
            if ("jdogo_decode".equals(t.get("name").asText())) decodeTool = t;
            if ("jdogo_compute".equals(t.get("name").asText())) computeTool = t;
        }
        assertThat(decodeTool).isNotNull();
        assertThat(decodeTool.has("outputSchema")).isTrue();
        // MCP 2025-06-18: every outputSchema is an object schema
        assertThat(decodeTool.get("outputSchema").get("type").asText()).isEqualTo("object");
        assertThat(decodeTool.get("outputSchema").get("required").get(0).asText()).isEqualTo("value");
        assertThat(computeTool).isNotNull();
        assertThat(computeTool.has("outputSchema")).isTrue();
        assertThat(computeTool.get("outputSchema").get("type").asText()).isEqualTo("object");
    }

    @Test
    @DisplayName("structuredContent in tools/call matches original JSON for 2025-06-18 and is absent for 2024-11-05")
    void testStructuredContentInToolCalls() throws Exception {
        String rows = "[{\"city\":\"Cairo\",\"qty\":3,\"open\":true},{\"city\":\"Lima\",\"qty\":5,\"open\":false}]";
        String doc = "@city,qty,open\nCairo,3,true\nLima,5,false";

        // 1. With 2025-06-18: structuredContent is included and equals original JSON
        server.setProtocolVersion("2025-06-18");
        String call2025Req = String.format("""
                {
                  "jsonrpc": "2.0",
                  "id": 30,
                  "method": "tools/call",
                  "params": {
                    "name": "jdogo_decode",
                    "arguments": {
                      "jdogo": %s
                    }
                  }
                }
                """, mapper.writeValueAsString(doc));

        JsonNode resp2025 = mapper.readTree(server.handleMessage(call2025Req));
        JsonNode result2025 = resp2025.get("result");
        assertThat(result2025.has("structuredContent")).isTrue();
        // structuredContent must be an object (MCP 2025-06-18); the decoded list sits under "value", unchanged
        assertThat(result2025.get("structuredContent").isObject()).isTrue();
        assertThat(result2025.get("structuredContent").get("value")).isEqualTo(mapper.readTree(rows));
        assertThat(result2025.get("content").get(0).get("text").asText()).isEqualTo(mapper.writeValueAsString(mapper.readTree(rows)));

        // Compute tool also sends structuredContent
        String computeReq = String.format("""
                {
                  "jsonrpc": "2.0",
                  "id": 31,
                  "method": "tools/call",
                  "params": {
                    "name": "jdogo_compute",
                    "arguments": {
                      "expression": "sum(qty)",
                      "json": %s
                    }
                  }
                }
                """, mapper.writeValueAsString(rows));
        JsonNode comp2025 = mapper.readTree(server.handleMessage(computeReq));
        JsonNode compRes = comp2025.get("result");
        assertThat(compRes.has("structuredContent")).isTrue();
        assertThat(compRes.get("structuredContent").isObject()).isTrue();
        assertThat(compRes.get("structuredContent").get("ok").asBoolean()).isTrue();
        assertThat(compRes.get("structuredContent").get("value").asDouble()).isEqualTo(8.0);

        // 2. With 2024-11-05: NO structuredContent, byte-identical to legacy behavior
        server.setProtocolVersion("2024-11-05");
        JsonNode resp2024 = mapper.readTree(server.handleMessage(call2025Req));
        JsonNode result2024 = resp2024.get("result");
        assertThat(result2024.has("structuredContent")).isFalse();
        assertThat(result2024.get("content").get(0).get("text").asText()).isEqualTo(mapper.writeValueAsString(mapper.readTree(rows)));
    }
}
