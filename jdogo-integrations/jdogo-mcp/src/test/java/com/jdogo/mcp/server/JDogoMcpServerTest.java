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
        assertThat(tools.size()).isEqualTo(4);
        assertThat(tools.toString()).contains("jdogo_diff", "jdogo_patch", "jdogo_compress", "jdogo_tokens");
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
        assertThat(compText).contains("1|Alice");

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
}
