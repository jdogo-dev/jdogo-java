package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Resource limits and fidelity rules of the proxy: frames, pending calls, blocks, duplicate keys. */
class McpProxyLimitsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CLASSPATH = System.getProperty("java.class.path");
    private static final String JAVA_BIN = ProcessHandle.current().info().command().orElse("java");

    private static McpProxy.ProxyConfig config(int maxFrame, int maxBlock, int maxPending, long ttlMillis) {
        return new McpProxy.ProxyConfig(100, Set.of(), EncodingType.O200K_BASE, "o200k_base", false, false,
                List.of(), maxFrame, maxBlock, maxPending, ttlMillis);
    }

    private static String call(int id) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":{\"name\":\"rows\",\"arguments\":{}}}";
    }

    private static String rowsJson(int n) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) rows.add(new LinkedHashMap<>(Map.of("id", i, "name", "User_" + i, "active", true)));
        return MAPPER.writeValueAsString(rows);
    }

    private static String result(int id, String text) throws Exception {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"content\":[{\"type\":\"text\",\"text\":"
                + MAPPER.writeValueAsString(text) + "}]}}";
    }

    // --- text after the JSON value (2.4.1) ----------------------------------------------------

    /** 2.4.0 rewrote "[...] (showing 24 of 500)" from the array alone and dropped the note. */
    @Test
    void textAfterTheJsonValueIsNeverDropped() throws Exception {
        for (String tail : new String[] {" (showing 24 of 500 users)", "\n[{\"id\":99}]", " {}", "\nok"}) {
            McpProxy.ProxyState st = new McpProxy.ProxyState(config(McpProxy.DEFAULT_MAX_FRAME_BYTES,
                    McpProxy.DEFAULT_MAX_BLOCK_CHARS, McpProxy.DEFAULT_MAX_PENDING_CALLS, McpProxy.DEFAULT_PENDING_TTL_MILLIS));
            McpProxy.trackClientLine(st, call(1));
            String line = result(1, rowsJson(40) + tail);
            assertThat(McpProxy.rewriteServerLine(st, line)).as("tail " + tail).isSameAs(line);
        }
        // the same rows without a tail are still rewritten
        McpProxy.ProxyState st = new McpProxy.ProxyState(config(McpProxy.DEFAULT_MAX_FRAME_BYTES,
                McpProxy.DEFAULT_MAX_BLOCK_CHARS, McpProxy.DEFAULT_MAX_PENDING_CALLS, McpProxy.DEFAULT_PENDING_TTL_MILLIS));
        McpProxy.trackClientLine(st, call(1));
        assertThat(McpProxy.rewriteServerLine(st, result(1, rowsJson(40)))).contains("\"jdogo\"");
    }

    // --- frames -------------------------------------------------------------------------------

    @Test
    void longMessagesComeOutInBoundedPartsWithEveryByte() throws Exception {
        byte[] big = new byte[1000];
        Arrays.fill(big, (byte) 'x');
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(big);
        all.write('\n');
        all.write("small\n".getBytes(StandardCharsets.UTF_8));
        all.write(big); // a long message cut off by the end of the stream

        McpProxy.MessageReader r = new McpProxy.MessageReader(new ByteArrayInputStream(all.toByteArray()), 100);
        ByteArrayOutputStream firstLong = new ByteArrayOutputStream();
        byte[] m;
        while ((m = r.next()) != null) {
            if (!r.partial()) break;
            assertThat(m.length).isLessThanOrEqualTo(100 + 65536);
            firstLong.write(m);
        }
        assertThat(firstLong.toByteArray()).hasSize(1001);
        assertThat(new String(m, StandardCharsets.UTF_8)).isEqualTo("small\n");
        assertThat(r.partial()).isFalse();

        ByteArrayOutputStream tail = new ByteArrayOutputStream();
        while ((m = r.next()) != null) {
            assertThat(r.partial()).isTrue();
            tail.write(m);
        }
        assertThat(tail.toByteArray()).isEqualTo(big);
    }

    @Test
    void relayStaysByteForByteWhenEveryMessageIsOverTheLimit() throws Exception {
        List<String> cmd = List.of(JAVA_BIN, "-cp", CLASSPATH, McpProxyExactnessTest.RawBytesServer.class.getName());
        McpProxy proxy = new McpProxy(new McpProxy.ProxyConfig(400, Set.of(), EncodingType.O200K_BASE, "o200k_base",
                false, false, cmd, 16, 1000, 10, 60_000));
        ByteArrayInputStream clientIn = new ByteArrayInputStream("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}\n"
                .getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream clientOut = new ByteArrayOutputStream();
        int code = proxy.run(clientIn, clientOut, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
        assertThat(code).isZero();
        assertThat(clientOut.toByteArray()).isEqualTo(McpProxyExactnessTest.RawBytesServer.output());
        assertThat(proxy.state().oversizedFrames()).isEqualTo(4);
    }

    // --- pending calls ------------------------------------------------------------------------

    @Test
    void oldestCallIsDroppedBeyondTheLimit() throws Exception {
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 2, 60_000));
        for (int id = 1; id <= 3; id++) McpProxy.trackClientLine(state, call(id));
        assertThat(state.pendingCalls()).hasSize(2);
        assertThat(state.droppedCalls()).isEqualTo(1);

        String text = rowsJson(40);
        String first = result(1, text);
        assertThat(McpProxy.rewriteServerLine(state, first)).isSameAs(first);
        String third = result(3, text);
        assertThat(McpProxy.rewriteServerLine(state, third)).isNotEqualTo(third);
    }

    @Test
    void lateResponsePassesThroughUnchanged() throws Exception {
        AtomicLong now = new AtomicLong(0);
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 10, 1_000), now::get);
        McpProxy.trackClientLine(state, call(7));
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(1_001));
        String line = result(7, rowsJson(40));
        assertThat(McpProxy.rewriteServerLine(state, line)).isSameAs(line);
        assertThat(state.expiredCalls()).isEqualTo(1);
    }

    @Test
    void expiredCallsAreSweptWhenNewCallsArrive() {
        AtomicLong now = new AtomicLong(0);
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 10, 1_000), now::get);
        for (int id = 1; id <= 5; id++) McpProxy.trackClientLine(state, call(id));
        now.addAndGet(TimeUnit.SECONDS.toNanos(2));
        McpProxy.trackClientLine(state, call(6));
        assertThat(state.pendingCalls().keySet()).extracting(McpProxy.IdKey::rawText).containsExactly("6");
        assertThat(state.expiredCalls()).isEqualTo(5);
    }

    @Test
    void cancelledCallIsForgotten() throws Exception {
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 10, 60_000));
        McpProxy.trackClientLine(state, call(4));
        McpProxy.trackClientMessage(state, ("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                + "\"params\":{\"requestId\":4,\"reason\":\"user\"}}\n").getBytes(StandardCharsets.UTF_8));
        assertThat(state.pendingCalls()).isEmpty();
        assertThat(state.cancelledCalls()).isEqualTo(1);
        String line = result(4, rowsJson(40));
        assertThat(McpProxy.rewriteServerLine(state, line)).isSameAs(line);
    }

    // --- blocks -------------------------------------------------------------------------------

    @Test
    void blockOverTheLimitIsNotRewritten() throws Exception {
        String text = rowsJson(40);
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, text.length() - 1, 10, 60_000));
        McpProxy.trackClientLine(state, call(1));
        String line = result(1, text);
        assertThat(McpProxy.rewriteServerLine(state, line)).isSameAs(line);
        assertThat(state.oversizedBlocks()).isEqualTo(1);
    }

    @Test
    void duplicateKeysInsideTheBlockAreNeverRewritten() throws Exception {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 40; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(i).append(",\"name\":\"a\",\"name\":\"User_").append(i).append("\"}");
        }
        String text = sb.append(']').toString();
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 10, 60_000));
        McpProxy.trackClientLine(state, call(1));
        String line = result(1, text);
        assertThat(McpProxy.rewriteServerLine(state, line)).isSameAs(line);
    }

    @Test
    void duplicateKeysInTheEnvelopeAreNeverReserialised() throws Exception {
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 10, 60_000));
        McpProxy.trackClientLine(state, call(1));
        String line = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"x\":1,\"x\":2,\"content\":[{\"type\":\"text\",\"text\":"
                + MAPPER.writeValueAsString(rowsJson(40)) + "}]}}";
        assertThat(McpProxy.rewriteServerLine(state, line)).isSameAs(line);
    }

    @Test
    void savingsAreCountedOnTheExactTextSent() throws Exception {
        McpProxy.ProxyState state = new McpProxy.ProxyState(config(1 << 20, 1 << 20, 10, 60_000));
        McpProxy.trackClientLine(state, call(1));
        String text = rowsJson(40);
        JsonNode block = MAPPER.readTree(McpProxy.rewriteServerLine(state, result(1, text)))
                .get("result").get("content").get(0);
        JsonNode meta = block.get("_meta").get("jdogo");
        int sent = ModelTokenizer.countTokens(block.get("text").asText(), EncodingType.O200K_BASE);
        int json = ModelTokenizer.countTokens(text, EncodingType.O200K_BASE);
        assertThat(meta.get("jsonTokens").asInt()).isEqualTo(json);
        assertThat(meta.get("jdogoTokens").asInt() + meta.get("instructionTokens").asInt()).isEqualTo(sent);
        assertThat(meta.get("savedTokens").asInt()).isEqualTo(json - sent);
    }

    // --- options ------------------------------------------------------------------------------

    @Test
    void limitOptionsAreParsedAndChecked() {
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        McpProxy.ProxyConfig c = McpProxy.parseArgs(new String[]{"--max-frame-bytes", "1024", "--max-block-chars=500",
                "--max-pending", "3", "--pending-ttl-seconds=5", "--", "srv"}, quiet);
        assertThat(c).isNotNull();
        assertThat(c.maxFrameBytes()).isEqualTo(1024);
        assertThat(c.maxBlockChars()).isEqualTo(500);
        assertThat(c.maxPendingCalls()).isEqualTo(3);
        assertThat(c.pendingTtlMillis()).isEqualTo(5_000);
        assertThat(McpProxy.parseArgs(new String[]{"--max-pending", "0", "--", "srv"}, quiet)).isNull();
        assertThat(McpProxy.parseArgs(new String[]{"--max-frame-bytes=x", "--", "srv"}, quiet)).isNull();
        assertThatThrownBy(() -> config(0, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
