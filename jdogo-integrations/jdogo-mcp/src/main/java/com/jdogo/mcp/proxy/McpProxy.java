package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jdogo.ai.JDogoAI;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.core.doc.DocCodec;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Transparent MCP optimization proxy that intercepts stdio JSON-RPC messages between
 * an MCP client and an MCP server. Rewrites model-facing text blocks into JDogo
 * format when it strictly reduces token consumption net of instruction overhead.
 */
public class McpProxy {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record IdKey(boolean isNumber, String rawText) {
        public static IdKey fromNode(JsonNode node) {
            if (node == null || node.isNull()) return null;
            if (node.isNumber()) {
                return new IdKey(true, node.asText());
            } else if (node.isTextual()) {
                return new IdKey(false, node.asText());
            } else {
                return new IdKey(false, node.toString());
            }
        }
    }

    public record ToolCallInfo(String toolName) {}

    public static class ToolStats {
        private final String tool;
        private long calls = 0;
        private long rewrittenBlocks = 0;
        private long jsonTokens = 0;
        private long jdogoTokensWithInstruction = 0;
        private long savedTokens = 0;

        public ToolStats(String tool) {
            this.tool = tool;
        }

        public synchronized void recordCall() {
            calls++;
        }

        public synchronized void recordRewrittenBlock(long jsonTok, long jdogoPlusInstrTok, long savedTok) {
            rewrittenBlocks++;
            jsonTokens += jsonTok;
            jdogoTokensWithInstruction += jdogoPlusInstrTok;
            savedTokens += savedTok;
        }

        public synchronized String tool() { return tool; }
        public synchronized long calls() { return calls; }
        public synchronized long rewrittenBlocks() { return rewrittenBlocks; }
        public synchronized long jsonTokens() { return jsonTokens; }
        public synchronized long jdogoTokensWithInstruction() { return jdogoTokensWithInstruction; }
        public synchronized long savedTokens() { return savedTokens; }
    }

    public record ProxyConfig(
            int minChars,
            Set<String> exclude,
            EncodingType encoding,
            String encodingName,
            boolean report,
            boolean dryRun,
            List<String> serverCommand
    ) {
        public static ProxyConfig defaults(List<String> serverCommand) {
            return new ProxyConfig(400, Collections.emptySet(), EncodingType.O200K_BASE, "o200k_base", false, false, serverCommand);
        }
    }

    public static class ProxyState {
        private final ProxyConfig config;
        private final Map<IdKey, ToolCallInfo> pendingCalls = new ConcurrentHashMap<>();
        private final Map<String, ToolStats> toolStats = new ConcurrentHashMap<>();

        public ProxyState(ProxyConfig config) {
            this.config = config != null ? config : ProxyConfig.defaults(Collections.emptyList());
        }

        public ProxyConfig config() {
            return config;
        }

        public Map<IdKey, ToolCallInfo> pendingCalls() {
            return pendingCalls;
        }

        public Map<String, ToolStats> toolStats() {
            return toolStats;
        }

        public ToolStats getOrCreateToolStats(String tool) {
            return toolStats.computeIfAbsent(tool, ToolStats::new);
        }
    }

    private final ProxyState state;

    public McpProxy(ProxyConfig config) {
        this.state = new ProxyState(config);
    }

    public ProxyState state() {
        return state;
    }

    /**
     * Inspects client-to-server JSON-RPC line to track requests targeting "tools/call".
     */
    public static void trackClientLine(ProxyState state, String line) {
        if (state == null || line == null || line.isEmpty()) return;
        if (!line.contains("\"tools/call\"")) return;

        try {
            JsonNode node = MAPPER.readTree(line);
            if (node == null || !node.isObject()) return;
            if (!node.has("method") || !"tools/call".equals(node.get("method").asText())) return;

            JsonNode idNode = node.get("id");
            IdKey idKey = IdKey.fromNode(idNode);
            if (idKey == null) return;

            String toolName = "";
            JsonNode params = node.get("params");
            if (params != null && params.has("name")) {
                toolName = params.get("name").asText();
            }

            state.pendingCalls().put(idKey, new ToolCallInfo(toolName));
        } catch (Exception ignored) {
            // Unparseable JSON client request - forwarded unchanged
        }
    }

    /**
     * Pure rewrite method for server-to-client JSON-RPC lines.
     * Rewrites eligible text blocks into JDogo when lossless and net token savings > 0.
     * Guaranteed to forward untouched on errors, exclusions, or dry-run.
     */
    public static String rewriteServerLine(ProxyState state, String line) {
        if (state == null || line == null || line.isEmpty()) return line;
        if (!line.contains("\"id\"")) return line;

        try {
            JsonNode root;
            try {
                root = MAPPER.readTree(line);
            } catch (Exception e) {
                return line;
            }

            if (root == null || !root.isObject()) return line;

            JsonNode idNode = root.get("id");
            IdKey idKey = IdKey.fromNode(idNode);
            if (idKey == null) return line;

            // Only responses matching an active tools/call request ID qualify
            ToolCallInfo callInfo = state.pendingCalls().remove(idKey);
            if (callInfo == null) {
                return line;
            }

            String toolName = callInfo.toolName();
            ToolStats stats = state.getOrCreateToolStats(toolName);
            stats.recordCall();

            // Untouched conditions: error response, isError: true, or excluded tool
            if (root.hasNonNull("error")) {
                return line;
            }

            JsonNode resultNode = root.get("result");
            if (resultNode == null || !resultNode.isObject()) {
                return line;
            }

            if (resultNode.path("isError").asBoolean(false)) {
                return line;
            }

            if (state.config().exclude().contains(toolName)) {
                return line;
            }

            JsonNode contentNode = resultNode.get("content");
            if (contentNode == null || !contentNode.isArray()) {
                return line;
            }

            ArrayNode contentArray = (ArrayNode) contentNode;
            boolean rewrittenAny = false;

            for (int i = 0; i < contentArray.size(); i++) {
                JsonNode block = contentArray.get(i);
                if (block == null || !block.isObject()) continue;

                if (!"text".equals(block.path("type").asText())) {
                    continue;
                }

                JsonNode textNode = block.get("text");
                if (textNode == null || !textNode.isTextual()) {
                    continue;
                }

                String originalText = textNode.asText();
                if (originalText.length() < state.config().minChars()) {
                    continue;
                }

                // Must parse as JSON object or array (scalars like "42" or "true" are left untouched)
                JsonNode parsedJson;
                try {
                    parsedJson = MAPPER.readTree(originalText);
                } catch (Exception e) {
                    continue;
                }

                if (parsedJson == null || (!parsedJson.isObject() && !parsedJson.isArray())) {
                    continue;
                }

                Object value;
                try {
                    value = MAPPER.treeToValue(parsedJson, Object.class);
                } catch (Exception e) {
                    continue;
                }

                // 1. Encode with DocCodec.encode(value)
                String jdogo;
                try {
                    jdogo = DocCodec.encode(value);
                } catch (Exception e) {
                    continue;
                }

                if (jdogo == null || jdogo.isEmpty()) {
                    continue;
                }

                // 2. Check that the text is lossless: DocCodec.encode(DocCodec.decode(jdogo)) must equal DocCodec.encode(value)
                try {
                    Object decoded = DocCodec.decode(jdogo);
                    String reencoded = DocCodec.encode(decoded);
                    if (!reencoded.equals(jdogo)) {
                        continue;
                    }
                } catch (Exception e) {
                    continue;
                }

                // 3. Count tokens
                int jsonTokens = ModelTokenizer.countTokens(originalText, state.config().encoding());
                int jdogoTokens = ModelTokenizer.countTokens(jdogo, state.config().encoding());
                String instruction = JDogoAI.instructionFor(jdogo);
                int instructionTokens = ModelTokenizer.countTokens(instruction, state.config().encoding());

                // 4. Replace only when jdogoTokens + instructionTokens < jsonTokens
                if (jdogoTokens + instructionTokens >= jsonTokens) {
                    continue;
                }

                int savedTokens = jsonTokens - jdogoTokens - instructionTokens;
                stats.recordRewrittenBlock(jsonTokens, jdogoTokens + instructionTokens, savedTokens);
                rewrittenAny = true;

                if (!state.config().dryRun()) {
                    ObjectNode blockObj = (ObjectNode) block;
                    // 5. The new text is instructionFor(jdogo) + "\n" + jdogo
                    blockObj.put("text", instruction + "\n" + jdogo);

                    // 6. Add per-block _meta: {"jdogo": {"jsonTokens": N, "jdogoTokens": N, "instructionTokens": N, "savedTokens": N, "tokenizer": "..."}}
                    ObjectNode metaNode;
                    if (blockObj.has("_meta") && blockObj.get("_meta").isObject()) {
                        metaNode = (ObjectNode) blockObj.get("_meta");
                    } else {
                        metaNode = blockObj.putObject("_meta");
                    }

                    ObjectNode jdogoMeta = metaNode.putObject("jdogo");
                    jdogoMeta.put("jsonTokens", jsonTokens);
                    jdogoMeta.put("jdogoTokens", jdogoTokens);
                    jdogoMeta.put("instructionTokens", instructionTokens);
                    jdogoMeta.put("savedTokens", savedTokens);
                    jdogoMeta.put("tokenizer", state.config().encodingName());
                }
            }

            // 7. A response with at least one rewritten block is reserialised once, on one line.
            // Every other response stays as the original bytes.
            if (rewrittenAny && !state.config().dryRun()) {
                return MAPPER.writeValueAsString(root);
            } else {
                return line;
            }

        } catch (Throwable t) {
            System.err.println("McpProxy: error rewriting response: " + t.getMessage());
            return line;
        }
    }

    /**
     * Executes the proxy loop connecting client streams with the spawned child server process.
     */
    public int run(InputStream clientIn, OutputStream clientOut, PrintStream errStream) throws IOException, InterruptedException {
        List<String> cmd = state.config().serverCommand();
        if (cmd == null || cmd.isEmpty()) {
            errStream.println("McpProxy error: No server command specified after '--'.");
            return 1;
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        Process child = pb.start();

        // Relay child stderr to proxy stderr
        Thread stderrThread = new Thread(() -> {
            try {
                byte[] buf = new byte[8192];
                int n;
                InputStream errIn = child.getErrorStream();
                while ((n = errIn.read(buf)) != -1) {
                    errStream.write(buf, 0, n);
                    errStream.flush();
                }
            } catch (IOException ignored) {}
        }, "mcp-proxy-stderr");
        stderrThread.setDaemon(true);
        stderrThread.start();

        // Relay Client In -> Child Out (Thread 1)
        Thread stdinThread = new Thread(() -> {
            try {
                BufferedReader reader = new BufferedReader(new InputStreamReader(clientIn, StandardCharsets.UTF_8));
                OutputStream childIn = child.getOutputStream();
                String line;
                while ((line = reader.readLine()) != null) {
                    trackClientLine(state, line);
                    byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
                    childIn.write(bytes);
                    childIn.flush();
                }
            } catch (IOException ignored) {
            } finally {
                try {
                    child.getOutputStream().close();
                } catch (IOException ignored) {}
                try {
                    boolean exited = child.waitFor(5, TimeUnit.SECONDS);
                    if (!exited) {
                        child.destroyForcibly();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    child.destroyForcibly();
                }
            }
        }, "mcp-proxy-stdin");
        stdinThread.setDaemon(true);
        stdinThread.start();

        // Relay Child Out -> Client Out (Thread 2)
        try {
            BufferedReader childReader = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
            OutputStreamWriter writer = new OutputStreamWriter(clientOut, StandardCharsets.UTF_8);
            String line;
            while ((line = childReader.readLine()) != null) {
                String processedLine = rewriteServerLine(state, line);
                writer.write(processedLine + "\n");
                writer.flush();
            }
        } catch (IOException ignored) {}

        int exitCode = child.waitFor();

        if (state.config().report()) {
            printReport(state, errStream);
        }

        return exitCode;
    }

    /**
     * Formats and prints the tool token savings report to stderr.
     */
    public static void printReport(ProxyState state, PrintStream err) {
        err.println("=== JDogo MCP Proxy Report ===");
        err.printf(Locale.US, "%-22s | %8s | %10s | %12s | %15s | %12s | %8s%n",
                "Tool", "Calls", "Rewritten", "JSON Tokens", "JDogo + Instr", "Saved Tokens", "Saved %");
        err.println("-----------------------+----------+------------+--------------+-----------------+--------------+---------");

        List<ToolStats> sorted = new ArrayList<>(state.toolStats().values());
        sorted.sort(Comparator.comparing(ToolStats::tool));

        long totalCalls = 0;
        long totalRewritten = 0;
        long totalJson = 0;
        long totalJdogo = 0;
        long totalSaved = 0;

        for (ToolStats s : sorted) {
            totalCalls += s.calls();
            totalRewritten += s.rewrittenBlocks();
            totalJson += s.jsonTokens();
            totalJdogo += s.jdogoTokensWithInstruction();
            totalSaved += s.savedTokens();

            double pct = s.jsonTokens() > 0 ? ((double) s.savedTokens() / s.jsonTokens()) * 100.0 : 0.0;
            err.printf(Locale.US, "%-22s | %,8d | %,10d | %,12d | %,15d | %,12d | %7.1f%%%n",
                    s.tool(), s.calls(), s.rewrittenBlocks(), s.jsonTokens(), s.jdogoTokensWithInstruction(), s.savedTokens(), pct);
        }

        err.println("-----------------------+----------+------------+--------------+-----------------+--------------+---------");
        double totalPct = totalJson > 0 ? ((double) totalSaved / totalJson) * 100.0 : 0.0;
        err.printf(Locale.US, "%-22s | %,8d | %,10d | %,12d | %,15d | %,12d | %7.1f%%%n",
                "Total", totalCalls, totalRewritten, totalJson, totalJdogo, totalSaved, totalPct);
        err.println("==============================");
    }

    /**
     * Parses CLI arguments for "mcp proxy [options] -- <server command...>".
     */
    public static ProxyConfig parseArgs(String[] args, PrintStream err) {
        int minChars = 400;
        Set<String> exclude = new HashSet<>();
        EncodingType encoding = EncodingType.O200K_BASE;
        String encodingName = "o200k_base";
        boolean report = false;
        boolean dryRun = false;
        List<String> serverCmd = new ArrayList<>();

        for (String a : args) {
            if ("-h".equals(a) || "--help".equals(a) || "help".equals(a)) {
                printProxyHelp(err);
                return null;
            }
        }

        int separatorIdx = -1;
        for (int i = 0; i < args.length; i++) {
            if ("--".equals(args[i])) {
                separatorIdx = i;
                break;
            }
        }

        if (separatorIdx == -1 || separatorIdx == args.length - 1) {
            err.println("Error: Missing target server command separator '--'.");
            err.println("Usage: jdogo mcp proxy [options] -- <server command> [args...]");
            return null;
        }

        for (int i = separatorIdx + 1; i < args.length; i++) {
            serverCmd.add(args[i]);
        }

        for (int i = 0; i < separatorIdx; i++) {
            String arg = args[i];
            if ("--min-chars".equals(arg) && i + 1 < separatorIdx) {
                try {
                    minChars = Integer.parseInt(args[++i]);
                } catch (NumberFormatException e) {
                    err.println("Error: Invalid number for --min-chars: " + args[i]);
                    return null;
                }
            } else if (arg.startsWith("--min-chars=")) {
                try {
                    minChars = Integer.parseInt(arg.substring("--min-chars=".length()));
                } catch (NumberFormatException e) {
                    err.println("Error: Invalid number for --min-chars: " + arg);
                    return null;
                }
            } else if ("--exclude".equals(arg) && i + 1 < separatorIdx) {
                String[] tools = args[++i].split(",");
                for (String t : tools) {
                    if (!t.trim().isEmpty()) exclude.add(t.trim());
                }
            } else if (arg.startsWith("--exclude=")) {
                String[] tools = arg.substring("--exclude=".length()).split(",");
                for (String t : tools) {
                    if (!t.trim().isEmpty()) exclude.add(t.trim());
                }
            } else if ("--encoding".equals(arg) && i + 1 < separatorIdx) {
                String enc = args[++i];
                if ("cl100k_base".equalsIgnoreCase(enc)) {
                    encoding = EncodingType.CL100K_BASE;
                    encodingName = "cl100k_base";
                } else if ("o200k_base".equalsIgnoreCase(enc)) {
                    encoding = EncodingType.O200K_BASE;
                    encodingName = "o200k_base";
                } else {
                    err.println("Error: Unsupported encoding: " + enc + " (expected o200k_base or cl100k_base)");
                    return null;
                }
            } else if (arg.startsWith("--encoding=")) {
                String enc = arg.substring("--encoding=".length());
                if ("cl100k_base".equalsIgnoreCase(enc)) {
                    encoding = EncodingType.CL100K_BASE;
                    encodingName = "cl100k_base";
                } else if ("o200k_base".equalsIgnoreCase(enc)) {
                    encoding = EncodingType.O200K_BASE;
                    encodingName = "o200k_base";
                } else {
                    err.println("Error: Unsupported encoding: " + enc + " (expected o200k_base or cl100k_base)");
                    return null;
                }
            } else if ("--report".equals(arg)) {
                report = true;
            } else if ("--dry-run".equals(arg)) {
                dryRun = true;
            } else if ("-h".equals(arg) || "--help".equals(arg) || "help".equals(arg)) {
                printProxyHelp(err);
                return null;
            } else {
                err.println("Error: Unknown proxy option: " + arg);
                printProxyHelp(err);
                return null;
            }
        }

        return new ProxyConfig(minChars, Collections.unmodifiableSet(exclude), encoding, encodingName, report, dryRun, Collections.unmodifiableList(serverCmd));
    }

    public static void printProxyHelp(PrintStream out) {
        out.println("JDogo MCP Optimization Proxy");
        out.println("Usage: jdogo mcp proxy [options] -- <server command> [args...]");
        out.println();
        out.println("Options:");
        out.println("  --min-chars <N>                Smallest JSON text to consider (default: 400)");
        out.println("  --exclude <a,b>                Tool names never rewritten");
        out.println("  --encoding <o200k_base|cl100k_base> Tokenizer encoding (default: o200k_base)");
        out.println("  --report                       Print tool savings report to stderr on exit");
        out.println("  --dry-run                      Measure and report but forward everything unchanged");
        out.println("  --                             Command separator (required; child command follows)");
    }

    public static int runCli(String[] args, InputStream in, OutputStream out, PrintStream err) {
        ProxyConfig config = parseArgs(args, err);
        if (config == null) {
            return 1;
        }

        try {
            McpProxy proxy = new McpProxy(config);
            return proxy.run(in, out, err);
        } catch (Exception e) {
            err.println("McpProxy execution failed: " + e.getMessage());
            return 1;
        }
    }
}
