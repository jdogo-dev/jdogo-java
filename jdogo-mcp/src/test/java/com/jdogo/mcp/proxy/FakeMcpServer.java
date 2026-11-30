package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class FakeMcpServer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) {
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;

                JsonNode req = MAPPER.readTree(line);
                String method = req.path("method").asText("");
                JsonNode id = req.get("id");

                if ("initialize".equals(method)) {
                    ObjectNode res = MAPPER.createObjectNode();
                    res.put("jsonrpc", "2.0");
                    res.set("id", id);
                    ObjectNode result = res.putObject("result");
                    result.put("protocolVersion", "2025-06-18");
                    result.putObject("serverInfo").put("name", "fake-mcp").put("version", "1.0.0");
                    result.putObject("capabilities").putObject("tools");
                    send(res);
                } else if ("tools/list".equals(method)) {
                    ObjectNode res = MAPPER.createObjectNode();
                    res.put("jsonrpc", "2.0");
                    res.set("id", id);
                    ArrayNode tools = res.putObject("result").putArray("tools");
                    tools.addObject().put("name", "large_array");
                    tools.addObject().put("name", "small_array");
                    tools.addObject().put("name", "non_json");
                    tools.addObject().put("name", "is_error");
                    tools.addObject().put("name", "image_block");
                    tools.addObject().put("name", "notify_and_call");
                    tools.addObject().put("name", "exit_with_code");
                    send(res);
                } else if ("tools/call".equals(method)) {
                    String toolName = req.path("params").path("name").asText("");
                    handleToolCall(id, toolName);
                } else {
                    ObjectNode res = MAPPER.createObjectNode();
                    res.put("jsonrpc", "2.0");
                    res.set("id", id);
                    res.putObject("result");
                    send(res);
                }
            }
        } catch (Exception e) {
            System.err.println("FakeMcpServer error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void handleToolCall(JsonNode id, String toolName) throws Exception {
        if ("exit_with_code".equals(toolName)) {
            System.exit(42);
            return;
        }

        if ("notify_and_call".equals(toolName)) {
            // Server-initiated notification sent between responses
            ObjectNode notif = MAPPER.createObjectNode();
            notif.put("jsonrpc", "2.0");
            notif.put("method", "notifications/progress");
            notif.putObject("params").put("progress", 50).put("total", 100);
            send(notif);
        }

        ObjectNode res = MAPPER.createObjectNode();
        res.put("jsonrpc", "2.0");
        res.set("id", id);
        ObjectNode result = res.putObject("result");

        if ("is_error".equals(toolName)) {
            result.put("isError", true);
            ArrayNode content = result.putArray("content");
            ObjectNode block = content.addObject();
            block.put("type", "text");
            block.put("text", createLargeJson(30));
        } else if ("image_block".equals(toolName)) {
            ArrayNode content = result.putArray("content");
            ObjectNode block = content.addObject();
            block.put("type", "image");
            block.put("data", "fakebase64pngdata");
            block.put("mimeType", "image/png");
        } else if ("non_json".equals(toolName)) {
            ArrayNode content = result.putArray("content");
            ObjectNode block = content.addObject();
            block.put("type", "text");
            block.put("text", "Server query completed successfully without JSON tabular formatting.");
        } else if ("small_array".equals(toolName)) {
            ArrayNode content = result.putArray("content");
            ObjectNode block = content.addObject();
            block.put("type", "text");
            block.put("text", "[{\"id\":1,\"name\":\"A\"}]");
        } else {
            // default / large_array / notify_and_call
            ArrayNode content = result.putArray("content");
            ObjectNode block = content.addObject();
            block.put("type", "text");
            block.put("text", createLargeJson(50));
        }

        send(res);
    }

    public static String createLargeJson(int count) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", 1000 + i);
            row.put("title", "Record number " + i);
            row.put("status", i % 2 == 0 ? "ACTIVE" : "PENDING");
            row.put("score", 88.5 + (i * 0.25));
            rows.add(row);
        }
        return MAPPER.writeValueAsString(rows);
    }

    private static void send(JsonNode node) {
        System.out.println(node.toString());
        System.out.flush();
    }
}
