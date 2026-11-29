package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

class McpProxyProcessTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CLASSPATH = System.getProperty("java.class.path");
    private static final String JAVA_BIN = ProcessHandle.current().info().command().orElse("java");

    @Test
    void testProxyInFrontOfFakeMcpServer() throws Exception {
        List<String> childCmd = List.of(JAVA_BIN, "-cp", CLASSPATH, FakeMcpServer.class.getName());
        McpProxy.ProxyConfig config = new McpProxy.ProxyConfig(
                200,
                Collections.emptySet(),
                EncodingType.O200K_BASE,
                "o200k_base",
                true,
                false,
                childCmd
        );

        PipedOutputStream clientOutPipe = new PipedOutputStream();
        PipedInputStream proxyInPipe = new PipedInputStream(clientOutPipe);

        PipedOutputStream proxyOutPipe = new PipedOutputStream();
        PipedInputStream clientInPipe = new PipedInputStream(proxyOutPipe);

        ByteArrayOutputStream errBaos = new ByteArrayOutputStream();
        PrintStream proxyErr = new PrintStream(errBaos, true, StandardCharsets.UTF_8);

        McpProxy proxy = new McpProxy(config);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Integer> proxyFuture = executor.submit(() -> proxy.run(proxyInPipe, proxyOutPipe, proxyErr));

        PrintWriter clientWriter = new PrintWriter(new OutputStreamWriter(clientOutPipe, StandardCharsets.UTF_8), true);
        BufferedReader clientReader = new BufferedReader(new InputStreamReader(clientInPipe, StandardCharsets.UTF_8));

        // 1. initialize
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        String initResp = clientReader.readLine();
        assertThat(initResp).contains("\"protocolVersion\":\"2025-06-18\"");
        assertThat(initResp).contains("\"serverInfo\"");

        // 2. tools/list
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}");
        String listResp = clientReader.readLine();
        assertThat(listResp).contains("\"tools\"");

        // 3. tools/call large_array -> rewritten and lossless
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"large_array\",\"arguments\":{}}}");
        String largeResp = clientReader.readLine();
        JsonNode largeNode = MAPPER.readTree(largeResp);
        JsonNode largeBlock = largeNode.get("result").get("content").get(0);
        assertThat(largeBlock.get("_meta").has("jdogo")).isTrue();
        String text = largeBlock.get("text").asText();
        int nl = text.indexOf('\n');
        assertThat(nl).isGreaterThan(0);
        String jdogoPart = text.substring(nl + 1);
        Object decoded = DocCodec.decode(jdogoPart);
        // Same values; numbers compared as decimals (the spec lets writers use 89 or 89.0)
        Object original = new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readValue(FakeMcpServer.createLargeJson(50), Object.class);
        assertThat(McpProxy.sameValue(original, decoded)).isTrue();

        // 4. tools/call small_array -> left untouched
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"small_array\",\"arguments\":{}}}");
        String smallResp = clientReader.readLine();
        assertThat(smallResp).doesNotContain("\"_meta\"");
        JsonNode smallNode = MAPPER.readTree(smallResp);
        assertThat(smallNode.get("result").get("content").get(0).get("text").asText()).isEqualTo("[{\"id\":1,\"name\":\"A\"}]");

        // 5. tools/call non_json -> left untouched
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"non_json\",\"arguments\":{}}}");
        String nonJsonResp = clientReader.readLine();
        assertThat(nonJsonResp).doesNotContain("\"_meta\"");
        assertThat(nonJsonResp).contains("without JSON tabular formatting");

        // 6. tools/call is_error -> left untouched
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"is_error\",\"arguments\":{}}}");
        String isErrorResp = clientReader.readLine();
        assertThat(isErrorResp).contains("\"isError\":true");
        assertThat(isErrorResp).doesNotContain("\"_meta\"");

        // 7. tools/call image_block -> left untouched
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"image_block\",\"arguments\":{}}}");
        String imageResp = clientReader.readLine();
        assertThat(imageResp).contains("\"type\":\"image\"");
        assertThat(imageResp).doesNotContain("\"_meta\"");

        // 8. tools/call notify_and_call -> notification passes through untouched, response is rewritten
        clientWriter.println("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"notify_and_call\",\"arguments\":{}}}");
        String notifLine = clientReader.readLine();
        assertThat(notifLine).contains("\"method\":\"notifications/progress\"");
        assertThat(notifLine).contains("\"progress\":50");

        String callResp = clientReader.readLine();
        assertThat(callResp).contains("\"id\":8");
        assertThat(callResp).contains("\"_meta\"");

        // Close client stdin to trigger clean shutdown
        clientOutPipe.close();

        int exitCode = proxyFuture.get(10, TimeUnit.SECONDS);
        assertThat(exitCode).isEqualTo(0);
        executor.shutdownNow();

        // Verify report on stderr
        String report = errBaos.toString(StandardCharsets.UTF_8);
        assertThat(report).contains("=== JDogo MCP Proxy Report ===");
        assertThat(report).contains("large_array");
        assertThat(report).contains("Total");
    }

    @Test
    void testExitCodePropagation() throws Exception {
        List<String> childCmd = List.of(JAVA_BIN, "-cp", CLASSPATH, FakeMcpServer.class.getName());
        McpProxy.ProxyConfig config = new McpProxy.ProxyConfig(
                200, Collections.emptySet(), EncodingType.O200K_BASE, "o200k_base", false, false, childCmd
        );

        PipedOutputStream clientOutPipe = new PipedOutputStream();
        PipedInputStream proxyInPipe = new PipedInputStream(clientOutPipe);
        PipedOutputStream proxyOutPipe = new PipedOutputStream();
        PipedInputStream clientInPipe = new PipedInputStream(proxyOutPipe);

        McpProxy proxy = new McpProxy(config);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Integer> proxyFuture = executor.submit(() -> proxy.run(proxyInPipe, proxyOutPipe, System.err));

        PrintWriter writer = new PrintWriter(new OutputStreamWriter(clientOutPipe, StandardCharsets.UTF_8), true);
        // Request tool that exits with code 42
        writer.println("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\",\"params\":{\"name\":\"exit_with_code\"}}");

        int exitCode = proxyFuture.get(10, TimeUnit.SECONDS);
        assertThat(exitCode).isEqualTo(42);
        executor.shutdownNow();
    }

    @Test
    void testProxyInFrontOfJDogoMcpServer() throws Exception {
        List<String> childCmd = List.of(JAVA_BIN, "-cp", CLASSPATH, "com.jdogo.mcp.server.JDogoMcpServer");
        McpProxy.ProxyConfig config = new McpProxy.ProxyConfig(
                200, Collections.emptySet(), EncodingType.O200K_BASE, "o200k_base", true, false, childCmd
        );

        PipedOutputStream clientOutPipe = new PipedOutputStream();
        PipedInputStream proxyInPipe = new PipedInputStream(clientOutPipe);
        PipedOutputStream proxyOutPipe = new PipedOutputStream();
        PipedInputStream clientInPipe = new PipedInputStream(proxyOutPipe);

        ByteArrayOutputStream errBaos = new ByteArrayOutputStream();
        PrintStream proxyErr = new PrintStream(errBaos, true, StandardCharsets.UTF_8);

        McpProxy proxy = new McpProxy(config);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Integer> proxyFuture = executor.submit(() -> proxy.run(proxyInPipe, proxyOutPipe, proxyErr));

        PrintWriter writer = new PrintWriter(new OutputStreamWriter(clientOutPipe, StandardCharsets.UTF_8), true);
        BufferedReader reader = new BufferedReader(new InputStreamReader(clientInPipe, StandardCharsets.UTF_8));

        // 1. initialize
        writer.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        String initResp = reader.readLine();
        assertThat(initResp).contains("\"protocolVersion\":\"2025-06-18\"");

        // 2. tools/list
        writer.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}");
        String listResp = reader.readLine();
        assertThat(listResp).contains("jdogo_decode");

        // 3. tools/call of jdogo_decode with a table
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            rows.add(Map.of("id", i, "name", "User" + i, "active", true));
        }
        String jdogoPayload = DocCodec.encode(rows);
        String escapedPayload = MAPPER.writeValueAsString(jdogoPayload);

        writer.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"jdogo_decode\",\"arguments\":{\"jdogo\":" + escapedPayload + "}}}");
        String decodeResp = reader.readLine();

        JsonNode root = MAPPER.readTree(decodeResp);
        assertThat(root.has("result")).isTrue();
        JsonNode result = root.get("result");

        // structuredContent equals original JSON
        assertThat(result.has("structuredContent")).isTrue();
        JsonNode structured = result.get("structuredContent");
        assertThat(structured.has("value")).isTrue();
        assertThat(structured.get("value").size()).isEqualTo(50);

        // Close client stdin
        clientOutPipe.close();
        int exitCode = proxyFuture.get(10, TimeUnit.SECONDS);
        assertThat(exitCode).isEqualTo(0);
        executor.shutdownNow();

        // Check report table on stderr
        String report = errBaos.toString(StandardCharsets.UTF_8);
        assertThat(report).contains("=== JDogo MCP Proxy Report ===");
        assertThat(report).contains("jdogo_decode");
    }
}
