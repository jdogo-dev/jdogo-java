package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Review fixes: exact numbers, byte-for-byte relay, ids reused by server requests, existing _meta.jdogo. */
class McpProxyExactnessTest {

    private static final ObjectMapper EXACT = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String CLASSPATH = System.getProperty("java.class.path");
    private static final String JAVA_BIN = ProcessHandle.current().info().command().orElse("java");

    private static McpProxy.ProxyState state() {
        return new McpProxy.ProxyState(new McpProxy.ProxyConfig(400, Set.of(), EncodingType.O200K_BASE, "o200k_base",
                false, false, List.of()));
    }

    @Test
    void defaultMinimumIsTwoThousandCharacters() {
        // spec 2.4 rule 3.1: smaller results are left as they came
        assertThat(McpProxy.ProxyConfig.defaults(List.of()).minChars()).isEqualTo(2000);
    }

    private static String rows(String extraField) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 40; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(i).append(",\"name\":\"user_").append(i)
                    .append("\",\"status\":\"ACTIVE\"").append(extraField).append('}');
        }
        return sb.append(']').toString();
    }

    private static String call(Object id) {
        String idj = id instanceof String ? "\"" + id + "\"" : String.valueOf(id);
        return "{\"jsonrpc\":\"2.0\",\"id\":" + idj + ",\"method\":\"tools/call\",\"params\":{\"name\":\"t\",\"arguments\":{}}}";
    }

    private static String result(Object id, String text, String blockExtra) throws Exception {
        String idj = id instanceof String ? "\"" + id + "\"" : String.valueOf(id);
        return "{\"jsonrpc\":\"2.0\",\"id\":" + idj + ",\"result\":{\"content\":[{\"type\":\"text\",\"text\":"
                + EXACT.writeValueAsString(text) + blockExtra + "}]}}";
    }

    /** The JDogo part of a rewritten block, decoded, as an exact JSON tree. */
    private static JsonNode decodedJdogo(String response) throws Exception {
        String text = EXACT.readTree(response).path("result").path("content").get(0).path("text").asText();
        return EXACT.readTree(EXACT.writeValueAsString(DocCodec.decode(text.substring(text.indexOf('\n') + 1))));
    }

    @Test
    void numbersStayExact() throws Exception {
        // A decimal no double holds (1.2345678901234567891) keeps its block untouched (spec 2.4 rule 3.2):
        // JavaScript and Python readers would round it.
        McpProxy.ProxyState first = state();
        String noDouble = result(99, rows(",\"price\":1.2345678901234567891"), "");
        McpProxy.trackClientLine(first, call(99));
        assertThat(McpProxy.rewriteServerLine(first, noDouble)).isSameAs(noDouble);

        String[] fields = {
                ",\"n\":123456789012345678901234567890",
                ",\"tiny\":1e-7,\"hundred\":1E+2",
                ",\"zero\":-0,\"cents\":0.10",
        };
        int id = 1;
        for (String f : fields) {
            McpProxy.ProxyState st = state();
            String json = rows(f);
            McpProxy.trackClientLine(st, call(id));
            String out = McpProxy.rewriteServerLine(st, result(id, json, ""));
            id++;
            assertThat(out).as("rewritten: " + f).contains("\"_meta\"");
            JsonNode original = EXACT.readTree(json), back = decodedJdogo(out);
            for (int r = 0; r < original.size(); r++) {
                Iterator<Map.Entry<String, JsonNode>> a = original.get(r).fields(), b = back.get(r).fields();
                while (a.hasNext()) {
                    Map.Entry<String, JsonNode> x = a.next(), y = b.next();
                    assertThat(y.getKey()).isEqualTo(x.getKey());
                    if (x.getValue().isNumber()) {
                        assertThat(new BigDecimal(y.getValue().asText())).as(f)
                                .isEqualByComparingTo(new BigDecimal(x.getValue().asText()));
                    } else {
                        assertThat(y.getValue()).isEqualTo(x.getValue());
                    }
                }
            }
        }
    }

    @Test
    void numbersOutOfRangeAreNotRewritten() throws Exception {
        McpProxy.ProxyState st = state();
        String line = result(1, rows(",\"big\":1e400"), "");
        McpProxy.trackClientLine(st, call(1));
        assertThat(McpProxy.rewriteServerLine(st, line)).isSameAs(line);
    }

    @Test
    void serverRequestReusingAnIdDoesNotStealTheResponse() throws Exception {
        McpProxy.ProxyState st = state();
        McpProxy.trackClientLine(st, call(77));
        String serverRequest = "{\"jsonrpc\":\"2.0\",\"id\":77,\"method\":\"sampling/createMessage\",\"params\":{}}";
        assertThat(McpProxy.rewriteServerLine(st, serverRequest)).isSameAs(serverRequest);
        String out = McpProxy.rewriteServerLine(st, result(77, rows(""), ""));
        assertThat(out).contains("\"_meta\"");
    }

    @Test
    void existingMetaJdogoIsNeverOverwritten() throws Exception {
        McpProxy.ProxyState st = state();
        McpProxy.trackClientLine(st, call(5));
        String line = result(5, rows(""), ",\"_meta\":{\"jdogo\":{\"owner\":\"server\"},\"other\":1}");
        assertThat(McpProxy.rewriteServerLine(st, line)).isSameAs(line);
    }

    @Test
    void rewrittenMessageKeepsItsLineTerminator() throws Exception {
        McpProxy.ProxyState st = state();
        McpProxy.trackClientLine(st, call(9));
        byte[] in = (result(9, rows(""), "") + "\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] out = McpProxy.rewriteServerMessage(st, in);
        String s = new String(out, StandardCharsets.UTF_8);
        assertThat(s).contains("\"_meta\"").endsWith("}\r\n");
    }

    @Test
    void invalidUtf8IsForwardedUnchanged() throws Exception {
        McpProxy.ProxyState st = state();
        McpProxy.trackClientLine(st, call(10));
        byte[] good = result(10, rows(",\"s\":\"caf\""), "").getBytes(StandardCharsets.UTF_8);
        byte[] bad = Arrays.copyOf(good, good.length + 1);
        int at = new String(good, StandardCharsets.UTF_8).indexOf("caf") + 3;
        System.arraycopy(good, at, bad, at + 1, good.length - at);
        bad[at] = (byte) 0xE9; // a lone Latin-1 byte: not valid UTF-8
        assertThat(McpProxy.rewriteServerMessage(st, bad)).isSameAs(bad);
    }

    @Test
    void messageReaderSplitsOnlyAtNewline() throws Exception {
        byte[] big = new byte[200_000];
        Arrays.fill(big, (byte) 'x');
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write("a\r\n".getBytes(StandardCharsets.UTF_8));
        all.write("b,\rc\n".getBytes(StandardCharsets.UTF_8));
        all.write(big);
        all.write('\n');
        all.write("last".getBytes(StandardCharsets.UTF_8));
        McpProxy.MessageReader r = new McpProxy.MessageReader(new ByteArrayInputStream(all.toByteArray()));
        assertThat(new String(r.next(), StandardCharsets.UTF_8)).isEqualTo("a\r\n");
        assertThat(new String(r.next(), StandardCharsets.UTF_8)).isEqualTo("b,\rc\n");
        assertThat(r.next()).hasSize(big.length + 1);
        assertThat(new String(r.next(), StandardCharsets.UTF_8)).isEqualTo("last");
        assertThat(r.next()).isNull();
    }

    /** A fake server that writes awkward but legal bytes; the client must receive exactly those bytes. */
    public static final class RawBytesServer {
        static byte[] output() {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[][] parts = {
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/a\",\"params\":{\"x\":1}}\r\n".getBytes(StandardCharsets.UTF_8),
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/b\",\r\"params\":{\"y\":2}}\n".getBytes(StandardCharsets.UTF_8),
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/c\",\"params\":{\"s\":\"caf".getBytes(StandardCharsets.UTF_8),
                    {(byte) 0xE9},
                    "\"}}\n".getBytes(StandardCharsets.UTF_8),
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/d\",\"params\":{\"k\":\"😀\"}}".getBytes(StandardCharsets.UTF_8),
            };
            for (byte[] p : parts) o.writeBytes(p);
            return o.toByteArray();
        }

        public static void main(String[] args) throws IOException {
            new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
            System.out.write(output());
            System.out.flush();
            System.exit(0);
        }
    }

    @Test
    void relayIsByteForByte() throws Exception {
        List<String> cmd = List.of(JAVA_BIN, "-cp", CLASSPATH, RawBytesServer.class.getName());
        McpProxy proxy = new McpProxy(new McpProxy.ProxyConfig(400, Set.of(), EncodingType.O200K_BASE, "o200k_base",
                false, false, cmd));
        ByteArrayInputStream clientIn = new ByteArrayInputStream("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}\n"
                .getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream clientOut = new ByteArrayOutputStream();
        int code = proxy.run(clientIn, clientOut, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
        assertThat(code).isZero();
        assertThat(clientOut.toByteArray()).isEqualTo(RawBytesServer.output());
    }
}
