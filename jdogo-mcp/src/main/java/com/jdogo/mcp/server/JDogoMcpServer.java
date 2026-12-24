package com.jdogo.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jdogo.ai.optimizer.JDogoOptimizer;
import com.jdogo.ai.optimizer.OptimizedPayload;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.context.core.ContextDelta;
import com.jdogo.context.core.ContextEngine;
import com.jdogo.context.core.ContextSnapshot;
import com.jdogo.context.store.ContextStore;
import com.jdogo.context.store.InMemoryContextStore;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Model Context Protocol (MCP) Server for JDogo 2.0.
 * Exposes JDogo state serialization, diffing, atomic patching, and compression
 * as standard MCP Resources, Prompts, and Tools for AI agents (Claude, Cursor, Windsurf).
 */
public class JDogoMcpServer {

    public static final String PROTOCOL_VERSION_2025_06_18 = "2025-06-18";
    public static final String PROTOCOL_VERSION_2025_03_26 = "2025-03-26";
    public static final String PROTOCOL_VERSION_2024_11_05 = "2024-11-05";

    private static final Set<String> SUPPORTED_PROTOCOL_VERSIONS = Set.of(
            PROTOCOL_VERSION_2025_06_18,
            PROTOCOL_VERSION_2025_03_26,
            PROTOCOL_VERSION_2024_11_05
    );

    private final ObjectMapper mapper;
    private final ContextStore contextStore;
    private final ContextEngine contextEngine;
    private final JDogoOptimizer optimizer;
    private String negotiatedProtocolVersion = PROTOCOL_VERSION_2024_11_05;

    public JDogoMcpServer() {
        this(new InMemoryContextStore());
    }

    public JDogoMcpServer(ContextStore contextStore) {
        this.mapper = new ObjectMapper();
        this.contextStore = contextStore != null ? contextStore : new InMemoryContextStore();
        this.contextEngine = new ContextEngine();
        // jdogo_compress promises a JDogo document, so it is the only format; the receipt still measures JSON.
        this.optimizer = JDogoOptimizer.builder().formats(com.jdogo.api.FormatMode.COMPACT).build();
    }

    public ContextStore getContextStore() {
        return contextStore;
    }

    public String getProtocolVersion() {
        return negotiatedProtocolVersion;
    }

    public void setProtocolVersion(String version) {
        this.negotiatedProtocolVersion = version != null ? version : PROTOCOL_VERSION_2024_11_05;
    }

    public boolean supportsStructuredContent() {
        return negotiatedProtocolVersion != null && negotiatedProtocolVersion.compareTo(PROTOCOL_VERSION_2025_06_18) >= 0;
    }

    /**
     * Dispatches a single JSON-RPC 2.0 request and returns the response JSON.
     */
    public String handleMessage(String requestJson) {
        try {
            JsonNode req = mapper.readTree(requestJson);
            JsonNode resp = handleRequest(req);
            return resp != null ? mapper.writeValueAsString(resp) : null;
        } catch (Exception e) {
            return createErrorResponse(null, -32700, "Parse error: " + e.getMessage()).toString();
        }
    }

    /**
     * Processes a JSON-RPC 2.0 request node.
     */
    public JsonNode handleRequest(JsonNode req) {
        JsonNode id = req.get("id");
        String method = req.has("method") ? req.get("method").asText() : "";

        try {
            return switch (method) {
                case "initialize" -> handleInitialize(id, req.get("params"));
                case "ping" -> handlePing(id);
                case "resources/list" -> handleListResources(id);
                case "resources/read" -> handleReadResource(id, req.get("params"));
                case "tools/list" -> handleListTools(id);
                case "tools/call" -> handleCallTool(id, req.get("params"));
                case "notifications/initialized" -> null; // no response for notifications
                default -> createErrorResponse(id, -32601, "Method not found: " + method);
            };
        } catch (Exception e) {
            return createErrorResponse(id, -32603, "Internal error: " + e.getMessage());
        }
    }

    private JsonNode handleInitialize(JsonNode id, JsonNode params) {
        String clientVersion = params != null && params.has("protocolVersion")
                ? params.get("protocolVersion").asText()
                : "";
        if (SUPPORTED_PROTOCOL_VERSIONS.contains(clientVersion)) {
            this.negotiatedProtocolVersion = clientVersion;
        } else {
            this.negotiatedProtocolVersion = PROTOCOL_VERSION_2025_06_18;
        }

        ObjectNode res = mapper.createObjectNode();
        res.put("protocolVersion", this.negotiatedProtocolVersion);
        
        ObjectNode serverInfo = res.putObject("serverInfo");
        serverInfo.put("name", "jdogo-mcp-server");
        serverInfo.put("version", com.jdogo.JDogo.version());

        ObjectNode caps = res.putObject("capabilities");
        caps.putObject("resources").put("subscribe", false);
        caps.putObject("tools");
        caps.putObject("prompts");

        return createSuccessResponse(id, res);
    }

    private JsonNode handlePing(JsonNode id) {
        return createSuccessResponse(id, mapper.createObjectNode());
    }

    private JsonNode handleListResources(JsonNode id) {
        ObjectNode res = mapper.createObjectNode();
        ArrayNode resources = res.putArray("resources");

        // List active contexts in the store
        List<String> activeContexts = contextStore.listContexts("default");
        for (String ctxId : activeContexts) {
            ObjectNode r = resources.addObject();
            r.put("uri", "jdogo://context/default/" + ctxId);
            r.put("name", "Context: " + ctxId);
            r.put("mimeType", "text/plain");
            r.put("description", "JDogo 2.0 versioned execution context snapshot");
        }
        return createSuccessResponse(id, res);
    }

    private JsonNode handleReadResource(JsonNode id, JsonNode params) {
        String uri = params != null && params.has("uri") ? params.get("uri").asText() : "";
        if (!uri.startsWith("jdogo://context/")) {
            return createErrorResponse(id, -32602, "Invalid resource URI: " + uri);
        }

        String[] parts = uri.substring("jdogo://context/".length()).split("/", 2);
        String tenant = parts.length > 0 ? parts[0] : "default";
        String ctxId = parts.length > 1 ? parts[1] : "";

        Optional<ContextSnapshot> snapOpt = contextStore.load(tenant, ctxId);
        if (snapOpt.isEmpty()) {
            return createErrorResponse(id, -32602, "Resource not found: " + uri);
        }

        ContextSnapshot snapshot = snapOpt.get();
        ObjectNode res = mapper.createObjectNode();
        ArrayNode contents = res.putArray("contents");
        ObjectNode content = contents.addObject();
        content.put("uri", uri);
        content.put("mimeType", "text/plain");
        content.put("text", snapshot.toWireFormat());

        return createSuccessResponse(id, res);
    }

    private static void addTool(ArrayNode tools, String name, String description, String[][] props, String... required) {
        addTool(tools, name, description, null, props, required);
    }

    private static void addTool(ArrayNode tools, String name, String description, JsonNode outputSchema, String[][] props, String... required) {
        ObjectNode tool = tools.addObject();
        tool.put("name", name);
        tool.put("description", description);
        ObjectNode schema = tool.putObject("inputSchema");
        schema.put("type", "object");
        ObjectNode p = schema.putObject("properties");
        for (String[] prop : props) p.putObject(prop[0]).put("type", "string").put("description", prop[1]);
        ArrayNode req = schema.putArray("required");
        for (String r : required) req.add(r);
        if (outputSchema != null) {
            tool.set("outputSchema", outputSchema);
        }
    }

    private JsonNode handleListTools(JsonNode id) {
        ObjectNode res = mapper.createObjectNode();
        ArrayNode tools = res.putArray("tools");
        boolean structured = supportsStructuredContent();

        // 1. jdogo_diff
        ObjectNode toolDiff = tools.addObject();
        toolDiff.put("name", "jdogo_diff");
        toolDiff.put("description", "Calculate an atomic JDogo ContextDelta between a base snapshot and a target state.");
        ObjectNode diffSchema = toolDiff.putObject("inputSchema");
        diffSchema.put("type", "object");
        ObjectNode diffProps = diffSchema.putObject("properties");
        diffProps.putObject("base_snapshot").put("type", "string").put("description", "Wire format of base snapshot");
        diffProps.putObject("target_json").put("type", "string").put("description", "Target state as JSON string");
        diffSchema.putArray("required").add("base_snapshot").add("target_json");

        // 2. jdogo_patch
        ObjectNode toolPatch = tools.addObject();
        toolPatch.put("name", "jdogo_patch");
        toolPatch.put("description", "Apply a JDogo ContextDelta to a base snapshot atomically, advancing to target version.");
        ObjectNode patchSchema = toolPatch.putObject("inputSchema");
        patchSchema.put("type", "object");
        ObjectNode patchProps = patchSchema.putObject("properties");
        patchProps.putObject("base_snapshot").put("type", "string").put("description", "Wire format of base snapshot");
        patchProps.putObject("delta_wire").put("type", "string").put("description", "Wire format of ContextDelta");
        patchSchema.putArray("required").add("base_snapshot").add("delta_wire");

        // 3. jdogo_compress
        ObjectNode toolCompress = tools.addObject();
        toolCompress.put("name", "jdogo_compress");
        toolCompress.put("description", "Compress a JSON value into a JDogo document (keys once, then rows of values) to cut prompt tokens. Lossless.");
        ObjectNode compSchema = toolCompress.putObject("inputSchema");
        compSchema.put("type", "object");
        compSchema.putObject("properties").putObject("json").put("type", "string").put("description", "JSON payload to compress");
        compSchema.putArray("required").add("json");

        // 4. jdogo_tokens
        ObjectNode toolTokens = tools.addObject();
        toolTokens.put("name", "jdogo_tokens");
        toolTokens.put("description", "Count exact LLM prompt tokens using OpenAI cl100k_base or o200k_base (GPT-4o).");
        ObjectNode tokenSchema = toolTokens.putObject("inputSchema");
        tokenSchema.put("type", "object");
        ObjectNode tokenProps = tokenSchema.putObject("properties");
        tokenProps.putObject("text").put("type", "string").put("description", "Input text");
        tokenProps.putObject("encoding").put("type", "string").put("description", "Tokenizer encoding: o200k_base or cl100k_base");
        tokenSchema.putArray("required").add("text");

        // 5. jdogo_decode
        ObjectNode decodeOutput = null;
        if (structured) {
            // MCP requires structuredContent to be an object, so the decoded value (often a list) goes under "value"
            decodeOutput = mapper.createObjectNode();
            decodeOutput.put("type", "object");
            decodeOutput.putObject("properties").putObject("value")
                    .put("description", "The decoded JSON value: object, list, string, number, boolean or null");
            decodeOutput.putArray("required").add("value");
        }
        addTool(tools, "jdogo_decode", "Decode a JDogo document (or plain JSON) back into JSON, exactly.",
                decodeOutput, new String[][] {{"jdogo", "JDogo document"}}, "jdogo");

        // 6. jdogo_prompt
        addTool(tools, "jdogo_prompt", "Build the prompt JDogo sends to a model: a short instruction, the data in JDogo, and the question.",
                new String[][] {{"question", "The question about the data"}, {"json", "The data as a JSON string"}}, "question", "json");

        // 7. jdogo_schema_card
        addTool(tools, "jdogo_schema_card", "Summarise a table as a schema card (columns, types, ranges, example values) instead of sending its rows.",
                new String[][] {{"json", "A JSON array of objects"}}, "json");

        // 8. jdogo_compute
        ObjectNode computeOutput = null;
        if (structured) {
            computeOutput = mapper.createObjectNode();
            computeOutput.put("type", "object");
            ObjectNode p = computeOutput.putObject("properties");
            p.putObject("ok").put("type", "boolean").put("description", "Whether the computation succeeded");
            p.putObject("value").put("description", "Computed result value (number, boolean, or string)");
            p.putObject("error").put("type", "string").put("description", "Error message if computation failed");
            p.putObject("matched_rows").put("type", "integer").put("description", "Rows the answer counts");
            p.putObject("total_rows").put("type", "integer").put("description", "Rows in the table");
            p.putObject("complete").put("type", "boolean")
                    .put("description", "False when values were left out, so the answer does not cover the whole table");
            p.putObject("verified").put("type", "string")
                    .put("description", "The independent check: passed, mismatch: ..., not checked: ..., or incomplete: <why>");
            p.putObject("skipped_non_numeric").put("type", "integer").put("description", "Values left out because they are not numbers");
            p.putObject("added_exactly_from_text").put("type", "integer")
                    .put("description", "Whole numbers written as text with more than 15 digits, added exactly to the sum");
            computeOutput.putArray("required").add("ok");
        }
        addTool(tools, "jdogo_compute",
                "Compute an exact answer over a table locally, from a query such as 'count where status = \"open\"', "
                        + "'sum(total) where region in [\"EU\"]' or 'avg(price)'. Use it for counts and totals instead of reading rows.",
                computeOutput, new String[][] {{"expression", "The query"}, {"json", "A JSON array of objects"}}, "expression", "json");

        return createSuccessResponse(id, res);
    }

    private JsonNode handleCallTool(JsonNode id, JsonNode params) throws Exception {
        if (params == null || !params.has("name")) {
            return createErrorResponse(id, -32602, "Missing tool name in params");
        }
        String toolName = params.get("name").asText();
        JsonNode args = params.get("arguments");
        if (args == null || args.isNull()) args = mapper.createObjectNode();
        if (!args.isObject()) {
            return createErrorResponse(id, -32602, "arguments must be an object for tool " + toolName);
        }

        ObjectNode content = mapper.createObjectNode();
        content.put("type", "text");
        JsonNode structuredContent = null;

        try {
            switch (toolName) {
                case "jdogo_diff" -> {
                    String baseWire = arg(args, toolName, "base_snapshot");
                    String targetJson = arg(args, toolName, "target_json");
                    ContextSnapshot base = ContextSnapshot.fromWireFormat(baseWire);
                    Map<String, Object> targetMap = mapper.readValue(targetJson, Map.class);
                    ContextDelta delta = contextEngine.diff(base, targetMap);
                    int tokens = ModelTokenizer.countTokens(delta.toWireFormat(), EncodingType.O200K_BASE);
                    content.put("text", delta.toWireFormat() + "\n# Tokens (o200k_base): " + tokens);
                }
                case "jdogo_patch" -> {
                    String baseWire = arg(args, toolName, "base_snapshot");
                    String deltaWire = arg(args, toolName, "delta_wire");
                    ContextSnapshot base = ContextSnapshot.fromWireFormat(baseWire);
                    ContextDelta delta = ContextDelta.fromWireFormat(deltaWire);
                    ContextSnapshot patched = contextEngine.apply(base, delta);
                    content.put("text", patched.toWireFormat());
                }
                case "jdogo_compress" -> {
                    String json = arg(args, toolName, "json");
                    Object parsed = mapper.readValue(json, Object.class);
                    OptimizedPayload opt = optimizer.optimize(parsed);
                    Map<String, Object> r = opt.receipt();
                    int instruction = (int) r.get("instructionTokens");
                    int total = opt.tokenCount() + instruction;
                    String note = total < opt.baselineTokenCount()
                            ? String.format(Locale.US, "saves %d (%.1f%%)", opt.baselineTokenCount() - total,
                                (opt.baselineTokenCount() - total) * 100.0 / Math.max(1, opt.baselineTokenCount()))
                            : "JSON is cheaper for data this small";
                    content.put("text", opt.content() + String.format(Locale.US,
                            "%n# Tokens (o200k_base): JDogo %d + instruction %d = %d, JSON %d; %s",
                            opt.tokenCount(), instruction, total, opt.baselineTokenCount(), note));
                }
                case "jdogo_tokens" -> {
                    String text = arg(args, toolName, "text");
                    String enc = args.has("encoding") ? arg(args, toolName, "encoding") : "o200k_base";
                    EncodingType encodingType = "cl100k_base".equalsIgnoreCase(enc) ? EncodingType.CL100K_BASE : EncodingType.O200K_BASE;
                    int count = ModelTokenizer.countTokens(text, encodingType);
                    content.put("text", String.valueOf(count));
                }
                case "jdogo_decode" -> {
                    Object decoded = com.jdogo.core.doc.DocCodec.decode(arg(args, toolName, "jdogo"));
                    content.put("text", mapper.writeValueAsString(decoded));
                    if (supportsStructuredContent()) {
                        ObjectNode wrapped = mapper.createObjectNode();
                        wrapped.set("value", mapper.valueToTree(decoded));
                        structuredContent = wrapped;
                    }
                }
                case "jdogo_prompt" -> {
                    Object data = mapper.readValue(arg(args, toolName, "json"), Object.class);
                    content.put("text", com.jdogo.ai.JDogoAI.formatQueryPrompt(arg(args, toolName, "question"), data));
                }
                case "jdogo_schema_card" -> {
                    Object data = mapper.readValue(arg(args, toolName, "json"), Object.class);
                    content.put("text", com.jdogo.ai.compute.JDogoCompute.generateSchemaCard(data));
                }
                case "jdogo_compute" -> {
                    String expression = arg(args, toolName, "expression");
                    Object data = ComputeQuery.readJson(arg(args, toolName, "json"));
                    ObjectNode out = mapper.valueToTree(ComputeQuery.run(expression, data));
                    content.put("text", mapper.writeValueAsString(out));
                    if (supportsStructuredContent()) {
                        structuredContent = out;
                    }
                }
                default -> {
                    return createErrorResponse(id, -32602, "Unknown tool: " + toolName);
                }
            }
        } catch (InvalidArgument e) {
            return createErrorResponse(id, -32602, e.getMessage());
        } catch (Exception e) {
            // The tool ran and failed (bad JSON, a snapshot that fails its hash check...): report it as a tool
            // result so the agent sees the reason and can correct its call, as the MCP spec recommends.
            ObjectNode res = mapper.createObjectNode();
            res.putArray("content").addObject().put("type", "text")
                    .put("text", "Error in " + toolName + ": " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            res.put("isError", true);
            return createSuccessResponse(id, res);
        }

        ObjectNode res = mapper.createObjectNode();
        ArrayNode contentArr = res.putArray("content");
        contentArr.add(content);
        if (supportsStructuredContent() && structuredContent != null) {
            res.set("structuredContent", structuredContent);
        }
        return createSuccessResponse(id, res);
    }

    /** A missing or mistyped tool argument: answered with JSON-RPC -32602 (invalid params). */
    private static final class InvalidArgument extends RuntimeException {
        InvalidArgument(String message) { super(message); }
    }

    private static String arg(JsonNode args, String tool, String name) {
        JsonNode v = args.get(name);
        if (v == null || v.isNull()) throw new InvalidArgument("Missing required argument '" + name + "' for tool " + tool);
        if (!v.isTextual()) throw new InvalidArgument("Argument '" + name + "' for tool " + tool + " must be a string");
        return v.asText();
    }

    /**
     * Stdio loop for CLI or daemon usage by MCP clients.
     */
    public void startStdioServer(InputStream in, OutputStream out) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));

        String line;
        while ((line = reader.readLine()) != null) {
            if (line.trim().isEmpty()) continue;
            String resp = handleMessage(line);
            if (resp != null) {
                writer.write(resp);
                writer.newLine();
                writer.flush();
            }
        }
    }

    private JsonNode createSuccessResponse(JsonNode id, JsonNode result) {
        ObjectNode res = mapper.createObjectNode();
        res.put("jsonrpc", "2.0");
        res.set("id", id != null ? id : mapper.nullNode());
        res.set("result", result);
        return res;
    }

    private JsonNode createErrorResponse(JsonNode id, int code, String message) {
        ObjectNode res = mapper.createObjectNode();
        res.put("jsonrpc", "2.0");
        res.set("id", id != null ? id : mapper.nullNode());
        ObjectNode err = res.putObject("error");
        err.put("code", code);
        err.put("message", message);
        return res;
    }

    /**
     * Entry point to run JDogo MCP Server over standard input/output (stdio).
     */
    public static void main(String[] args) {
        JDogoMcpServer server = new JDogoMcpServer();
        try {
            server.startStdioServer(System.in, System.out);
        } catch (IOException e) {
            System.err.println("JDogo MCP Server error: " + e.getMessage());
            System.exit(1);
        }
    }
}

