package com.jdogo.mcp.proxy;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jdogo.ai.JDogoAI;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.core.doc.DocCodec;

import java.io.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Transparent MCP optimization proxy that intercepts stdio JSON-RPC messages between
 * an MCP client and an MCP server. Rewrites model-facing text blocks into JDogo
 * format when it strictly reduces token consumption net of instruction overhead.
 */
public class McpProxy {

    // Decimals as BigDecimal: a double would round long decimals before the lossless check could see it.
    // Duplicate keys are an error: a tree keeps only one of them, so a rewrite (or a re-serialised
    // envelope) would silently drop data. Such messages and blocks are forwarded unchanged.
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            // Text after the first JSON value is an error: otherwise "[...] (showing 24 of 500)" was rewritten
            // from the array alone and the note was lost (2.4.0).
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** Default limits: a message above this many bytes is forwarded as it arrives, never parsed. */
    public static final int DEFAULT_MAX_FRAME_BYTES = 8 * 1024 * 1024;
    /** Smaller results (schemas, a few rows) save few tokens, and models read them best as they came (agent benchmark, run 4). */
    public static final int DEFAULT_MIN_CHARS = 2000;
    /** A text block above this many characters is never rewritten. */
    public static final int DEFAULT_MAX_BLOCK_CHARS = 1_000_000;
    /** Most tools/call requests waiting for a response; the oldest is dropped beyond this. */
    public static final int DEFAULT_MAX_PENDING_CALLS = 1024;
    /** A response arriving later than this after its request is forwarded unchanged. */
    public static final long DEFAULT_PENDING_TTL_MILLIS = 10 * 60 * 1000L;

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

    public record ToolCallInfo(String toolName, long startedNanos) {
        public ToolCallInfo(String toolName) {
            this(toolName, System.nanoTime());
        }
    }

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
            List<String> serverCommand,
            int maxFrameBytes,
            int maxBlockChars,
            int maxPendingCalls,
            long pendingTtlMillis,
            boolean compact,
            boolean sessionNote,
            boolean endMark,
            int maxResultChars
    ) {
        public ProxyConfig {
            if (maxResultChars < 0) throw new IllegalArgumentException("maxResultChars must not be negative");
            if (maxFrameBytes <= 0) throw new IllegalArgumentException("maxFrameBytes must be positive");
            if (maxBlockChars <= 0) throw new IllegalArgumentException("maxBlockChars must be positive");
            if (maxPendingCalls <= 0) throw new IllegalArgumentException("maxPendingCalls must be positive");
            if (pendingTtlMillis <= 0) throw new IllegalArgumentException("pendingTtlMillis must be positive");
        }

        /** No limit on the text of a result (rule 3.12): the default. */
        public ProxyConfig(int minChars, Set<String> exclude, EncodingType encoding, String encodingName,
                           boolean report, boolean dryRun, List<String> serverCommand, int maxFrameBytes,
                           int maxBlockChars, int maxPendingCalls, long pendingTtlMillis, boolean compact,
                           boolean sessionNote, boolean endMark) {
            this(minChars, exclude, encoding, encodingName, report, dryRun, serverCommand, maxFrameBytes, maxBlockChars,
                    maxPendingCalls, pendingTtlMillis, compact, sessionNote, endMark, 0);
        }

        /** The session note on (rule 5.1) and no end mark (rule 3.11): the defaults. */
        public ProxyConfig(int minChars, Set<String> exclude, EncodingType encoding, String encodingName,
                           boolean report, boolean dryRun, List<String> serverCommand, int maxFrameBytes,
                           int maxBlockChars, int maxPendingCalls, long pendingTtlMillis, boolean compact) {
            this(minChars, exclude, encoding, encodingName, report, dryRun, serverCommand, maxFrameBytes, maxBlockChars,
                    maxPendingCalls, pendingTtlMillis, compact, true, false);
        }

        /** Readable output (the default, rule 3.3): every value written in full, the form models read best. */
        public ProxyConfig(int minChars, Set<String> exclude, EncodingType encoding, String encodingName,
                           boolean report, boolean dryRun, List<String> serverCommand, int maxFrameBytes,
                           int maxBlockChars, int maxPendingCalls, long pendingTtlMillis) {
            this(minChars, exclude, encoding, encodingName, report, dryRun, serverCommand, maxFrameBytes, maxBlockChars,
                    maxPendingCalls, pendingTtlMillis, false);
        }

        /** The configuration with the default limits. */
        public ProxyConfig(int minChars, Set<String> exclude, EncodingType encoding, String encodingName,
                           boolean report, boolean dryRun, List<String> serverCommand) {
            this(minChars, exclude, encoding, encodingName, report, dryRun, serverCommand,
                    DEFAULT_MAX_FRAME_BYTES, DEFAULT_MAX_BLOCK_CHARS, DEFAULT_MAX_PENDING_CALLS, DEFAULT_PENDING_TTL_MILLIS);
        }

        public static ProxyConfig defaults(List<String> serverCommand) {
            return new ProxyConfig(DEFAULT_MIN_CHARS, Collections.emptySet(), EncodingType.O200K_BASE, "o200k_base", false, false, serverCommand);
        }
    }

    public static class ProxyState {
        private final ProxyConfig config;
        private final LongSupplier clock;
        // Insertion order is arrival order, so the eldest entry is the oldest request.
        private final LinkedHashMap<IdKey, ToolCallInfo> pendingCalls = new LinkedHashMap<>();
        private final Map<String, ToolStats> toolStats = new ConcurrentHashMap<>();
        private long droppedCalls, expiredCalls, cancelledCalls, oversizedFrames, oversizedBlocks;

        public ProxyState(ProxyConfig config) {
            this(config, System::nanoTime);
        }

        /** With a clock in nanoseconds, for tests of expiry. */
        public ProxyState(ProxyConfig config, LongSupplier clock) {
            this.config = config != null ? config : ProxyConfig.defaults(Collections.emptyList());
            this.clock = clock;
        }

        public ProxyConfig config() {
            return config;
        }

        /** A copy of the calls waiting for a response. */
        public synchronized Map<IdKey, ToolCallInfo> pendingCalls() {
            return new LinkedHashMap<>(pendingCalls);
        }

        /** Notes a tools/call request; drops expired requests, then the oldest beyond the limit. */
        public synchronized void addPending(IdKey id, String toolName) {
            long now = clock.getAsLong();
            expire(now);
            pendingCalls.remove(id); // a reused id counts as the newest request
            pendingCalls.put(id, new ToolCallInfo(toolName, now));
            while (pendingCalls.size() > config.maxPendingCalls()) {
                Iterator<IdKey> eldest = pendingCalls.keySet().iterator();
                eldest.next();
                eldest.remove();
                droppedCalls++;
            }
        }

        /** The waiting request this response answers, or null when there is none or it expired. */
        public synchronized ToolCallInfo takePending(IdKey id) {
            ToolCallInfo info = pendingCalls.remove(id);
            if (info == null) return null;
            if (clock.getAsLong() - info.startedNanos() > ttlNanos()) {
                expiredCalls++;
                return null;
            }
            return info;
        }

        /** The ids of initialize requests waiting for their response (rule 5.1); a session has one, so at most 8 are held. */
        private final Set<IdKey> initIds = new java.util.HashSet<>();

        public synchronized void addInit(IdKey id) {
            if (initIds.size() < 8) initIds.add(id);
        }

        public synchronized boolean takeInit(IdKey id) {
            return initIds.remove(id);
        }

        /** A request the client cancelled: its response, if any, is forwarded unchanged. */
        public synchronized void cancelPending(IdKey id) {
            if (pendingCalls.remove(id) != null) cancelledCalls++;
        }

        private long ttlNanos() {
            return TimeUnit.MILLISECONDS.toNanos(config.pendingTtlMillis());
        }

        private void expire(long now) {
            Iterator<ToolCallInfo> it = pendingCalls.values().iterator();
            while (it.hasNext()) {
                if (now - it.next().startedNanos() <= ttlNanos()) break; // the rest are newer
                it.remove();
                expiredCalls++;
            }
        }

        synchronized void noteOversizedFrame() { oversizedFrames++; }
        synchronized void noteOversizedBlock() { oversizedBlocks++; }

        public synchronized long droppedCalls() { return droppedCalls; }
        public synchronized long expiredCalls() { return expiredCalls; }
        public synchronized long cancelledCalls() { return cancelledCalls; }
        public synchronized long oversizedFrames() { return oversizedFrames; }
        public synchronized long oversizedBlocks() { return oversizedBlocks; }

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
        boolean call = line.contains("\"tools/call\"");
        if (!call && !line.contains("\"notifications/cancelled\"") && !line.contains("\"initialize\"")) return;

        try {
            JsonNode node = MAPPER.readTree(line);
            if (node == null || !node.isObject()) return;
            String method = node.path("method").asText("");
            if ("notifications/cancelled".equals(method)) {
                IdKey cancelled = IdKey.fromNode(node.path("params").get("requestId"));
                if (cancelled != null) state.cancelPending(cancelled);
                return;
            }
            if ("initialize".equals(method)) {
                IdKey init = IdKey.fromNode(node.get("id"));
                if (init != null) state.addInit(init);
                return;
            }
            if (!"tools/call".equals(method)) return;

            JsonNode idNode = node.get("id");
            IdKey idKey = IdKey.fromNode(idNode);
            if (idKey == null) return;

            String toolName = "";
            JsonNode params = node.get("params");
            if (params != null && params.has("name")) {
                toolName = params.get("name").asText();
            }

            state.addPending(idKey, toolName);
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
            // A server-to-client request (it has a method) can reuse an id the client chose; only
            // responses can answer a pending tools/call.
            if (root.has("method")) return line;

            JsonNode idNode = root.get("id");
            IdKey idKey = IdKey.fromNode(idNode);
            if (idKey == null) return line;

            if (state.takeInit(idKey)) {
                // Rule 5.1: the response to initialize gains the session note
                if (!state.config().sessionNote() || state.config().dryRun()) return line;
                JsonNode result = root.get("result");
                if (result == null || !result.isObject()) return line;
                JsonNode old = result.get("instructions");
                if (old != null && !old.isTextual()) return line;
                String noted = Splice.note(line, old == null ? SESSION_NOTE : old.asText() + "\n\n" + SESSION_NOTE, old != null, result.isEmpty());
                return noted != null ? noted : line;
            }

            // Only responses matching an active tools/call request ID qualify
            ToolCallInfo callInfo = state.takePending(idKey);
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
            List<BlockEdit> edits = new ArrayList<>();

            for (int i = 0; i < contentArray.size(); i++) {
                JsonNode block = contentArray.get(i);
                if (block == null || !block.isObject()) continue;

                if (!"text".equals(block.path("type").asText())) {
                    continue;
                }

                if (block.path("_meta").has("jdogo")) {
                    continue; // the server already set _meta.jdogo; never overwrite it
                }

                JsonNode textNode = block.get("text");
                if (textNode == null || !textNode.isTextual()) {
                    continue;
                }

                String originalText = textNode.asText();
                if (originalText.length() < state.config().minChars()) {
                    continue;
                }
                if (originalText.length() > state.config().maxBlockChars()) {
                    state.noteOversizedBlock();
                    continue;
                }

                // A JSON object or array (rule 3.1), the same value written as a Python literal (rule 3.7), or
                // a few lines of text and then JSON to the end (rule 3.8). Anything else is left untouched.
                Candidate cand = candidateOrPart(originalText);
                if (cand == null) {
                    continue;
                }
                JsonNode parsedJson = cand.json();

                // The values every JDogo reader can hold: integers exact, a decimal only when a double
                // gives it back exactly, keys in their order. Anything else is not rewritten (rule 3.2).
                Object value = portableValue(parsedJson);
                if (value == null) {
                    continue;
                }

                // 1. Encode: readable by default, every value written in full, no prefix or suffix taken out (rule 3.3); compact on request,
                // smaller but with prefixes, differences and dictionaries a model has to undo
                String jdogo;
                try {
                    jdogo = state.config().compact() ? DocCodec.encode(value) : DocCodec.encodeLegibleVerbatim(value);
                } catch (Exception e) {
                    continue;
                }

                if (jdogo == null || jdogo.isEmpty()) {
                    continue;
                }

                // 2. Lossless: decoding the JDogo must give exactly the values of the original JSON text
                // (numbers compared as decimals, so 1.0 and 1 are equal but 1.2345678901234567891 is kept).
                try {
                    if (!sameValue(value, DocCodec.decode(jdogo))) {
                        continue;
                    }
                } catch (Exception e) {
                    continue;
                }

                // 3. Count tokens of the exact text that would be sent: any kept lines (rule 3.8), the
                // instruction, a line break, JDogo
                String instruction = JDogoAI.instructionFor(jdogo);
                if ("part".equals(cand.source())) {
                    // Rule 3.10: the table is a part, and the instruction must not call it complete
                    instruction = partInstruction(instruction, cand.json().size());
                    if (instruction == null) {
                        continue;
                    }
                }
                // Rule 3.11: a table of two or more rows can end with a line that says so
                String end = state.config().endMark() ? endMark(instruction, cand) : "";
                String replacement = cand.kept() + instruction + "\n" + jdogo + end + (cand.tail().isEmpty() ? "" : "\n" + cand.tail());
                // Rule 3.12: a table longer than the limit is cut to its first rows, and the instruction says which rows are missing
                int cutTo = 0;
                int allRows = 0;
                int limit = state.config().maxResultChars();
                if (limit > 0 && replacement.length() > limit && value instanceof List<?> rows) {
                    Cut c = cutToFit(state.config(), cand, rows, originalText);
                    if (c != null) {
                        replacement = c.text();
                        jdogo = c.jdogo();
                        cutTo = c.rows();
                        allRows = rows.size();
                    }
                }
                int jsonTokens = ModelTokenizer.countTokens(originalText, state.config().encoding());
                int sentTokens = ModelTokenizer.countTokens(replacement, state.config().encoding());

                // 4. Replace only when the replacement costs fewer tokens than the original text
                if (sentTokens >= jsonTokens) {
                    continue;
                }

                int jdogoTokens = ModelTokenizer.countTokens(jdogo, state.config().encoding());
                // What the instruction and its line break add to the JDogo payload
                int instructionTokens = sentTokens - jdogoTokens;
                int savedTokens = jsonTokens - sentTokens;
                stats.recordRewrittenBlock(jsonTokens, sentTokens, savedTokens);
                rewrittenAny = true;

                if (!state.config().dryRun()) {
                    // 5. The new text is instructionFor(jdogo) + "\n" + jdogo, and the block gains
                    // _meta.jdogo = {"jsonTokens", "jdogoTokens", "instructionTokens", "savedTokens", "tokenizer"}
                    String meta = "{\"jsonTokens\":" + jsonTokens + ",\"jdogoTokens\":" + jdogoTokens
                            + ",\"instructionTokens\":" + instructionTokens + ",\"savedTokens\":" + savedTokens
                            + ",\"tokenizer\":" + jsonString(state.config().encodingName())
                            + (cand.source() == null ? "" : ",\"source\":" + jsonString(cand.source()))
                            + (cutTo == 0 ? "" : ",\"rows\":" + allRows + ",\"sentRows\":" + cutTo) + "}";
                    edits.add(new BlockEdit(i, replacement, meta, originalText));
                }
            }

            // 6. Only the rewritten text values change and _meta.jdogo is added: every other byte of the
            // response is kept as it came (number spelling, escapes, spacing, key order). A response that
            // cannot be spliced safely is forwarded unchanged.
            if (rewrittenAny && !edits.isEmpty()) {
                // Rule 3.9: a server may send a block's text again as a string member of result.structuredContent
                // (the filesystem server: {"content": text}), and some clients show the model that copy only.
                // Such a member gets the block's new text; any other structuredContent is kept as it is.
                List<CopyEdit> copies = new ArrayList<>();
                JsonNode structured = resultNode.get("structuredContent");
                if (structured != null && structured.isObject()) {
                    int index = 0;
                    for (JsonNode v : structured) {
                        if (v.isTextual()) {
                            String t = v.asText();
                            for (BlockEdit e : edits) {
                                if (e.original().equals(t)) {
                                    copies.add(new CopyEdit(index, e.text()));
                                    break;
                                }
                            }
                        }
                        index++;
                    }
                }
                String spliced = Splice.apply(line, edits, copies);
                return spliced != null ? spliced : line;
            }
            return line;

        } catch (Throwable t) {
            System.err.println("McpProxy: error rewriting response: " + t.getMessage());
            return line;
        }
    }

    /** At most this many lines of text before the JSON are kept (rule 3.8). */
    static final int MAX_KEPT_LINES = 3;
    /** ... and at most this many characters, line breaks included. */
    static final int MAX_KEPT_CHARS = 1000;

    /** What a block can be rewritten from: the JSON value, the text kept before it, and where it came from. */
    record Candidate(JsonNode json, String kept, String source, String tail) {
        Candidate(JsonNode json, String kept, String source) {
            this(json, kept, source, "");
        }
    }

    /** Rule 3.10: at most this many places in the text are tried as the first whole row of a part of an array. */
    static final int MAX_PART_STARTS = 64;

    /** ...and the cut text kept before the rows, and after them, is at most this long: a cut row can be as long as a row. */
    static final int MAX_PART_KEPT_CHARS = 4000;

    /**
     * Rule 5.1: what a client is told once, when the session opens. Without it, models asked for a file and, given a
     * table, read the file again (the agent benchmark: Codex up to three times in a row, each time the same table).
     */
    public static final String SESSION_NOTE = "Results of this server's tools may arrive as JDogo: the same data as the JSON, written as a compact table. "
            + "Such a result begins with a sentence that explains how to read it. It holds every value of the original, so calling the tool "
            + "again returns the same data: read the table, do not fetch it again. When that sentence says the rows are one part of a larger "
            + "result, the rows before or after them are in the other parts. A result is several times shorter than the same data as JSON, "
            + "so a file that looks large by its size or its first lines often fits in one result: ask for the whole result first, and for "
            + "parts only when the whole is refused.";

    /**
     * Rule 3.11: the line after the last row of a table, or "" when the instruction does not count the rows (fewer
     * than two rows, or a value that is not an array of rows). A model that cannot count 200 lines by eye sees where
     * they end.
     */
    static String endMark(String instruction, Candidate cand) {
        if (!cand.json().isArray()) return "";
        int n = cand.json().size();
        if ("part".equals(cand.source())) {
            return instruction.contains(n + " rows (one part of a larger result; the rows before or after it are not in this table)")
                    ? "\n(end of this part: " + n + " rows)" : "";
        }
        return instruction.contains("all " + n + " rows (the complete result; nothing was left out)") ? "\n(end of the table: " + n + " rows)" : "";
    }

    /** The instruction for a part of an array: the count text changed, or null when it is not there exactly once. */
    static String partInstruction(String instruction, int rows) {
        String all = "all " + rows + " rows (the complete result; nothing was left out)";
        int i = instruction.indexOf(all);
        if (i < 0 || instruction.indexOf(all, i + 1) >= 0) return null;
        return instruction.substring(0, i) + rows + " rows (one part of a larger result; the rows before or after it are not in this table)"
                + instruction.substring(i + all.length());
    }

    /** The first rows of a table that was longer than the limit (rule 3.12): the text to send, its JDogo, and how many rows it holds. */
    record Cut(String text, String jdogo, int rows) {
    }

    /**
     * Rule 3.12: the first rows of a table that is longer than maxResultChars, as many as fit, with an instruction
     * that says how many rows there are and which are missing. A client that refuses a long result shows the model
     * an error and none of the data (Claude Code, above about 50,000 characters); the model then asks for parts without
     * knowing how large a part may be. Null when fewer than two rows fit: the result then goes out whole.
     */
    static Cut cutToFit(ProxyConfig config, Candidate cand, List<?> rows, String original) {
        int n = rows.size();
        int lo = 2, hi = n - 1;
        Cut best = null;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Cut b = cutAt(config, cand, rows, original, mid);
            if (b != null && b.text().length() <= config.maxResultChars()) {
                best = b;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best;
    }

    private static Cut cutAt(ProxyConfig config, Candidate cand, List<?> rows, String original, int k) {
        List<Object> first = new ArrayList<>(rows.subList(0, k));
        String j;
        try {
            j = config.compact() ? DocCodec.encode(first) : DocCodec.encodeLegibleVerbatim(first);
            if (j == null || j.isEmpty() || !sameValue(first, DocCodec.decode(j))) return null;
        } catch (Exception e) {
            return null;
        }
        String ins = JDogoAI.instructionFor(j);
        String all = "all " + k + " rows (the complete result; nothing was left out)";
        int i = ins.indexOf(all);
        if (i < 0 || ins.indexOf(all, i + 1) >= 0) return null;
        int n = rows.size();
        String said = "part".equals(cand.source())
                ? "the first " + k + " of " + n + " rows of one part of a larger result (cut to fit a size limit; the other rows of this part, "
                        + "and the rows before or after it, are not in this table)"
                : "the first " + k + " of " + n + " rows (the result was cut to fit a size limit; rows " + (k + 1) + " to " + n
                        + " are not in this table: ask the tool for a smaller part to read them"
                        + (cand.source() == null ? lineNote(original, k) : "") + ")";
        return new Cut(cand.kept() + ins.substring(0, i) + said + ins.substring(i + all.length()) + "\n" + j, j, k);
    }

    /**
     * Where the first k rows end in the original text, for a model that asks the server for parts by line: "; in
     * the original text of T lines, these rows are lines 1 to L". Empty when the text is not an array of objects
     * written over several lines each.
     */
    static String lineNote(String t, int k) {
        int i = 0;
        while (i < t.length() && isWs(t.charAt(i))) i++;
        if (i >= t.length() || t.charAt(i) != '[') return "";
        i++;
        for (int r = 0; r < k; r++) {
            while (i < t.length() && (isWs(t.charAt(i)) || t.charAt(i) == ',')) i++;
            if (i >= t.length() || t.charAt(i) != '{') return "";
            i = objectEnd(t, i);
            if (i < 0) return "";
        }
        int end = t.length();
        while (end > 0 && isWs(t.charAt(end - 1))) end--;
        int last = lineOf(t, i);
        if (last < 2 * k) return "";
        return "; in the original text of " + lineOf(t, end) + " lines, these rows are lines 1 to " + last;
    }

    private static int lineOf(String t, int end) {
        int c = 1;
        for (int j = 0; j < end; j++) if (t.charAt(j) == '\n') c++;
        return c;
    }

    private static boolean isWs(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    /** The index after the object that starts at i (strings and nesting followed, nothing else checked), or -1 when it does not end. */
    private static int objectEnd(String t, int i) {
        int depth = 0;
        for (int j = i; j < t.length(); j++) {
            char c = t.charAt(j);
            if (c == '"') {
                for (j++; j < t.length() && t.charAt(j) != '"'; j++) if (t.charAt(j) == '\\') j++;
                if (j >= t.length()) return -1;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                if (--depth == 0) return j + 1;
                if (depth < 0) return -1;
            }
        }
        return -1;
    }

    /**
     * Rule 3.10: a part of a JSON array of objects, as a server gives it when it cuts its output by lines or
     * characters (the filesystem server's head and tail, the fetch server's pages). Whole rows are found between
     * an incomplete start and an incomplete end; both stay as they came (kept and tail, each at most
     * {@link #MAX_PART_KEPT_CHARS}).
     */
    static Candidate part(String text) {
        int tried = 0;
        char prev = 0; // the last character before j that is not white space
        for (int j = 0; j < text.length() && j <= MAX_PART_KEPT_CHARS && tried < MAX_PART_STARTS; j++) {
            char c = text.charAt(j);
            if (isWs(c)) continue;
            if (c == '{' && (prev == 0 || prev == ',' || prev == '[')) {
                tried++;
                ArrayNode rows = MAPPER.createArrayNode();
                int at = j;
                int last = j;
                for (;;) {
                    int end = objectEnd(text, at);
                    if (end < 0) break;
                    JsonNode v = container(text.substring(at, end));
                    if (v == null || !v.isObject()) break;
                    rows.add(v);
                    last = end;
                    int k = end;
                    while (k < text.length() && isWs(text.charAt(k))) k++;
                    if (k >= text.length() || text.charAt(k) != ',') break;
                    k++;
                    while (k < text.length() && isWs(text.charAt(k))) k++;
                    if (k >= text.length() || text.charAt(k) != '{') break;
                    at = k;
                }
                int close = last;
                while (close < text.length() && isWs(text.charAt(close))) close++;
                if (prev == '[' && close < text.length() && text.charAt(close) == ']') {
                    // The array that opens before this row closes after the last one: it is whole, not a part.
                    // It is a list inside a cut row, or the whole value with text after it (rule 3.1). The
                    // search goes on after it.
                    j = close;
                    prev = ']';
                    continue;
                }
                int endOfText = text.length();
                while (endOfText > 0 && isWs(text.charAt(endOfText - 1))) endOfText--;
                // An array that opens before this row and closes at the end of the text, with a row in it that
                // is not rewritable (a duplicate key), is whole too: the block stays as it came.
                if (prev == '[' && endOfText > 0 && text.charAt(endOfText - 1) == ']') return null;
                if (rows.size() >= 2 && text.length() - last <= MAX_PART_KEPT_CHARS) {
                    return new Candidate(rows, text.substring(0, j), "part", text.substring(last));
                }
            }
            prev = c;
        }
        return null;
    }

    /** {@link #candidate}, then a part of an array (rule 3.10) when the text is none of those. */
    static Candidate candidateOrPart(String text) {
        Candidate c = candidate(text);
        return c != null ? c : part(text);
    }

    /**
     * The JSON object or array a text block holds, or null: the text itself as JSON (rule 3.1); the text as a
     * Python literal, read by {@link PythonLiteral} (rule 3.7, source "python"); or one to {@link #MAX_KEPT_LINES}
     * lines of text, none starting with '[' or '{', then JSON that runs to the end of the text (rule 3.8, source
     * "lines"). In every case nothing may follow the value.
     */
    static Candidate candidate(String text) {
        JsonNode n = container(text);
        if (n != null) return new Candidate(n, "", null);
        String py = PythonLiteral.toJson(text);
        if (py != null) {
            n = container(py);
            if (n != null) return new Candidate(n, "", "python");
        }
        int start = 0;
        for (int k = 1; k <= MAX_KEPT_LINES; k++) {
            int nl = text.indexOf('\n', start);
            if (nl < 0) return null;
            char first = start < text.length() ? text.charAt(start) : 0;
            if (first == '[' || first == '{') return null; // a line that starts like JSON is not text to keep
            start = nl + 1;
            if (start > MAX_KEPT_CHARS) return null;
            char next = start < text.length() ? text.charAt(start) : 0;
            if (next == '[' || next == '{') {
                n = container(text.substring(start));
                if (n != null) return new Candidate(n, text.substring(0, start), "lines");
            }
        }
        return null;
    }

    /** The text as a JSON object or array with no duplicate key and nothing after it, or null. */
    private static JsonNode container(String text) {
        try {
            JsonNode n = MAPPER.readTree(text);
            return n != null && (n.isObject() || n.isArray()) ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static final java.util.regex.Pattern ARRAY_INDEX = java.util.regex.Pattern.compile("0|[1-9][0-9]{0,9}");

    /**
     * The parsed JSON as values every JDogo implementation holds exactly, or null when some value can't be:
     * integers become Long or BigInteger; a decimal becomes a Double only when the double's shortest spelling
     * is the same decimal (so 1e3 is 1000.0 and 0.1 is 0.1, but 12345678901234567890.123456789 is refused);
     * an object key that JavaScript would move to the front (an array index such as "2") is refused, since a
     * JavaScript reader could not keep the key order.
     */
    static Object portableValue(JsonNode n) {
        try {
            return portable(n);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Object portable(JsonNode n) {
        if (n.isObject()) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (Iterator<Map.Entry<String, JsonNode>> it = n.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                String k = e.getKey();
                if (ARRAY_INDEX.matcher(k).matches() && Long.parseLong(k) <= 4294967294L) {
                    throw new IllegalArgumentException("array-index key");
                }
                m.put(k, portable(e.getValue()));
            }
            return m;
        }
        if (n.isArray()) {
            List<Object> l = new ArrayList<>(n.size());
            for (JsonNode x : n) l.add(portable(x));
            return l;
        }
        if (n.isIntegralNumber()) {
            BigInteger b = n.bigIntegerValue();
            return b.bitLength() <= 63 ? (Object) b.longValue() : b;
        }
        if (n.isNumber()) {
            BigDecimal bd = n.decimalValue();
            double d = bd.doubleValue();
            if (Double.isInfinite(d) || Double.isNaN(d)) throw new IllegalArgumentException("out of range");
            if (new BigDecimal(com.jdogo.core.doc.DocEscaper.jsNumber(d)).compareTo(bd) != 0) {
                throw new IllegalArgumentException("not a double");
            }
            // A whole number written as a decimal (50.0, 1e3, -0.0) is that integer, as the TypeScript proxy holds
            // it, so both write the same readable text (rule 3.2: 50.0 is 50, -0.0 is 0)
            if (d == Math.rint(d)) {
                BigInteger b = new BigDecimal(d).toBigIntegerExact();
                return b.bitLength() <= 63 ? (Object) b.longValue() : b;
            }
            return d;
        }
        if (n.isTextual()) return n.textValue();
        if (n.isBoolean()) return n.booleanValue();
        if (n.isNull()) return null; // inside a container; the top level is always an object or array
        throw new IllegalArgumentException("unsupported node");
    }

    /** Same JSON value: numbers equal as decimals, objects with the same keys in the same order. */
    static boolean sameValue(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        }
        if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
            if (x.size() != y.size()) return false;
            Iterator<? extends Map.Entry<?, ?>> i = x.entrySet().iterator(), j = y.entrySet().iterator();
            while (i.hasNext()) {
                Map.Entry<?, ?> p = i.next(), q = j.next();
                if (!Objects.equals(p.getKey(), q.getKey()) || !sameValue(p.getValue(), q.getValue())) return false;
            }
            return true;
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) return false;
            for (int k = 0; k < x.size(); k++) if (!sameValue(x.get(k), y.get(k))) return false;
            return true;
        }
        return a.equals(b);
    }

    /** One rewritten block: its index in result.content, the new text, and the _meta.jdogo object. */
    record BlockEdit(int index, String text, String metaJdogo, String original) {}

    /** A member of result.structuredContent that repeats a rewritten block's text (rule 3.9): its position and the new text. */
    record CopyEdit(int index, String text) {}

    /**
     * A JSON string as ECMAScript's JSON.stringify writes it: quotes, backslash and the short escapes
     * (\\b \\f \\n \\r \\t), other control characters and lone surrogates as lowercase \\u00xx; everything
     * else as it is. Every proxy implementation writes replacement text this way, so the bytes match.
     */
    static String jsonString(String v) {
        StringBuilder sb = new StringBuilder(v.length() + 16).append('"');
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    boolean lone = Character.isHighSurrogate(ch) ? !(i + 1 < v.length() && Character.isLowSurrogate(v.charAt(i + 1)))
                            : Character.isLowSurrogate(ch) && !(i > 0 && Character.isHighSurrogate(v.charAt(i - 1)));
                    if (ch < 0x20 || lone) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }

    /**
     * Finds, in the original response text, the spans the edits touch (each block's "text" value, its "_meta"
     * value, and its closing brace) and rewrites only those. Returns null if the text does not have the shape
     * the tree had, so the caller forwards the message unchanged.
     */
    static final class Splice {
        private final String s;

        private Splice(String s) { this.s = s; }

        static String apply(String line, List<BlockEdit> edits, List<CopyEdit> copies) {
            try {
                return new Splice(line).run(edits, copies);
            } catch (RuntimeException e) {
                return null;
            }
        }

        /**
         * Rule 5.1: the response to initialize with result.instructions set to text, every other byte kept. The
         * value is replaced when the member exists; otherwise the member is added as the last one of result.
         * Null when the text does not have that shape.
         */
        static String note(String line, String text, boolean exists, boolean emptyResult) {
            try {
                Splice sp = new Splice(line);
                Member result = sp.member(sp.ws(0), "result");
                Member old = find(sp.members(result.start()), "instructions");
                if (exists) {
                    return old == null ? null : line.substring(0, old.start()) + jsonString(text) + line.substring(old.end());
                }
                if (old != null) return null;
                int close = result.end() - 1;
                return line.substring(0, close) + (emptyResult ? "" : ",") + "\"instructions\":" + jsonString(text) + line.substring(close);
            } catch (RuntimeException e) {
                return null;
            }
        }

        /** A member of an object: decoded key, value start and end (exclusive). */
        private record Member(String key, int start, int end) {}

        private String run(List<BlockEdit> edits, List<CopyEdit> copies) {
            int root = ws(0);
            Member result = member(root, "result");
            Member content = member(result.start(), "content");
            List<int[]> elements = elements(content.start());
            // [position, end, insertion]: replace s[position, end) with insertion; applied from the end
            List<Object[]> ops = new ArrayList<>();
            for (BlockEdit e : edits) {
                int[] el = elements.get(e.index());
                List<Member> ms = members(el[0]);
                Member text = find(ms, "text");
                Member meta = find(ms, "_meta");
                ops.add(new Object[] {text.start(), text.end(), jsonString(e.text())});
                if (meta != null && s.charAt(meta.start()) == '{') {
                    List<Member> mm = members(meta.start());
                    int close = meta.end() - 1;
                    ops.add(new Object[] {close, close, (mm.isEmpty() ? "" : ",") + "\"jdogo\":" + e.metaJdogo()});
                } else if (meta != null) {
                    ops.add(new Object[] {meta.start(), meta.end(), "{\"jdogo\":" + e.metaJdogo() + "}"});
                } else {
                    int close = el[1] - 1;
                    ops.add(new Object[] {close, close, ",\"_meta\":{\"jdogo\":" + e.metaJdogo() + "}"});
                }
            }
            if (!copies.isEmpty()) {
                List<Member> sm = members(member(result.start(), "structuredContent").start());
                for (CopyEdit c : copies) {
                    Member m = sm.get(c.index());
                    if (s.charAt(m.start()) != '"') throw new IllegalStateException("not a string");
                    ops.add(new Object[] {m.start(), m.end(), jsonString(c.text())});
                }
            }
            ops.sort((a, b) -> Integer.compare((int) b[0], (int) a[0]));
            StringBuilder out = new StringBuilder(s);
            for (Object[] op : ops) out.replace((int) op[0], (int) op[1], (String) op[2]);
            return out.toString();
        }

        private static Member find(List<Member> ms, String key) {
            for (Member m : ms) if (m.key().equals(key)) return m;
            return null;
        }

        private Member member(int objStart, String key) {
            Member m = find(members(objStart), key);
            if (m == null) throw new IllegalStateException("no " + key);
            return m;
        }

        private int ws(int i) {
            while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\n' || s.charAt(i) == '\r')) i++;
            return i;
        }

        private List<Member> members(int i) {
            if (s.charAt(i) != '{') throw new IllegalStateException("not an object");
            List<Member> out = new ArrayList<>();
            i = ws(i + 1);
            if (s.charAt(i) == '}') return out;
            while (true) {
                int keyEnd = skip(i);
                String key;
                try {
                    key = MAPPER.readValue(s.substring(i, keyEnd), String.class);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                i = ws(keyEnd);
                if (s.charAt(i) != ':') throw new IllegalStateException("expected :");
                int vs = ws(i + 1);
                int ve = skip(vs);
                out.add(new Member(key, vs, ve));
                i = ws(ve);
                if (s.charAt(i) == ',') { i = ws(i + 1); continue; }
                if (s.charAt(i) == '}') return out;
                throw new IllegalStateException("expected , or }");
            }
        }

        /** The [start, end) of each element of the array starting at i. */
        private List<int[]> elements(int i) {
            if (s.charAt(i) != '[') throw new IllegalStateException("not an array");
            List<int[]> out = new ArrayList<>();
            i = ws(i + 1);
            if (s.charAt(i) == ']') return out;
            while (true) {
                int end = skip(i);
                out.add(new int[] {i, end});
                i = ws(end);
                if (s.charAt(i) == ',') { i = ws(i + 1); continue; }
                if (s.charAt(i) == ']') return out;
                throw new IllegalStateException("expected , or ]");
            }
        }

        /** The end (exclusive) of the JSON value starting at i. */
        private int skip(int i) {
            char c = s.charAt(i);
            if (c == '"') {
                int j = i + 1;
                while (true) {
                    char d = s.charAt(j);
                    if (d == '\\') j += 2;
                    else if (d == '"') return j + 1;
                    else j++;
                }
            }
            if (c == '{' || c == '[') {
                char close = c == '{' ? '}' : ']';
                int j = ws(i + 1);
                if (s.charAt(j) == close) return j + 1;
                while (true) {
                    if (c == '{') {
                        j = ws(skip(j));
                        if (s.charAt(j) != ':') throw new IllegalStateException("expected :");
                        j = ws(j + 1);
                    }
                    j = ws(skip(j));
                    if (s.charAt(j) == ',') { j = ws(j + 1); continue; }
                    if (s.charAt(j) == close) return j + 1;
                    throw new IllegalStateException("bad container");
                }
            }
            int j = i;
            while (j < s.length() && "{}[],: \t\r\n".indexOf(s.charAt(j)) < 0) j++;
            if (j == i) throw new IllegalStateException("empty value");
            return j;
        }
    }

    /**
     * Splits a byte stream into messages at the byte '\n' only, keeping every byte (including a
     * '\r' before the '\n', a bare '\r' inside a message, and invalid UTF-8) exactly as received.
     */
    static final class MessageReader {
        private final InputStream in;
        private final int maxBytes;
        private final byte[] buf = new byte[65536];
        private int pos, len;
        private boolean streaming; // inside a message longer than maxBytes
        private boolean partial;

        MessageReader(InputStream in) {
            this(in, DEFAULT_MAX_FRAME_BYTES);
        }

        MessageReader(InputStream in, int maxBytes) {
            this.in = in;
            this.maxBytes = maxBytes;
        }

        /**
         * True when the bytes last returned by {@link #next()} belong to a message longer than the
         * limit. Such bytes are forwarded as they arrive and never parsed, so memory stays bounded.
         */
        boolean partial() {
            return partial;
        }

        /** The next message with its line terminator, or the bytes left at end of stream; null when done. */
        byte[] next() throws IOException {
            partial = false;
            ByteArrayOutputStream msg = null;
            while (true) {
                if (pos == len) {
                    len = in.read(buf);
                    pos = 0;
                    if (len <= 0) {
                        len = 0;
                        partial = streaming;
                        streaming = false;
                        return msg == null || msg.size() == 0 ? null : msg.toByteArray();
                    }
                }
                int nl = -1;
                for (int k = pos; k < len; k++) {
                    if (buf[k] == '\n') { nl = k; break; }
                }
                int end = nl < 0 ? len : nl + 1;
                if (streaming) {
                    byte[] out = Arrays.copyOfRange(buf, pos, end);
                    pos = end;
                    partial = true;
                    if (nl >= 0) streaming = false;
                    return out;
                }
                int have = msg == null ? 0 : msg.size();
                if (have + (end - pos) > maxBytes) {
                    // Too long to parse: hand on what we have, then the rest as it arrives.
                    if (msg == null) msg = new ByteArrayOutputStream(have + (end - pos));
                    msg.write(buf, pos, end - pos);
                    pos = end;
                    partial = true;
                    streaming = nl < 0;
                    return msg.toByteArray();
                }
                if (nl >= 0 && msg == null) {
                    byte[] out = Arrays.copyOfRange(buf, pos, end);
                    pos = end;
                    return out;
                }
                if (msg == null) msg = new ByteArrayOutputStream(Math.max(256, (end - pos) * 2));
                msg.write(buf, pos, end - pos);
                pos = end;
                if (nl >= 0) return msg.toByteArray();
            }
        }
    }

    private static boolean endsWithNewline(byte[] m) {
        return m.length > 0 && m[m.length - 1] == '\n';
    }

    /** Length of the line terminator at the end of a message: 2 for CRLF, 1 for LF, 0 for none. */
    static int terminatorLength(byte[] m) {
        int n = m.length;
        if (n > 0 && m[n - 1] == '\n') return n > 1 && m[n - 2] == '\r' ? 2 : 1;
        return 0;
    }

    /** The bytes as text, or null when they are not valid UTF-8 (such a message is never rewritten). */
    static String strictUtf8(byte[] b, int len) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b, 0, len)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int k = 0; k < needle.length; k++) if (hay[i + k] != needle[k]) continue outer;
            return true;
        }
        return false;
    }

    private static final byte[] TOOLS_CALL = "tools/call".getBytes(StandardCharsets.UTF_8);
    private static final byte[] CANCELLED = "notifications/cancelled".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INITIALIZE = "initialize".getBytes(StandardCharsets.UTF_8);

    /**
     * One server-to-client message, as bytes: the original bytes unless a tools/call result was
     * rewritten, in which case the rewritten JSON followed by the original line terminator.
     */
    public static byte[] rewriteServerMessage(ProxyState state, byte[] message) {
        int term = terminatorLength(message);
        String text = strictUtf8(message, message.length - term);
        if (text == null) return message;
        String out = rewriteServerLine(state, text);
        if (out == text) return message; // rewriteServerLine returns its argument when nothing changed
        byte[] body = out.getBytes(StandardCharsets.UTF_8);
        byte[] result = Arrays.copyOf(body, body.length + term);
        System.arraycopy(message, message.length - term, result, body.length, term);
        return result;
    }

    /** Notes a client-to-server message; the message itself is always forwarded as received. */
    public static void trackClientMessage(ProxyState state, byte[] message) {
        if (!contains(message, TOOLS_CALL) && !contains(message, CANCELLED) && !contains(message, INITIALIZE)) return;
        String text = strictUtf8(message, message.length - terminatorLength(message));
        if (text != null) trackClientLine(state, text);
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
                MessageReader reader = new MessageReader(clientIn, state.config().maxFrameBytes());
                OutputStream childIn = child.getOutputStream();
                byte[] msg;
                while ((msg = reader.next()) != null) {
                    if (!reader.partial()) trackClientMessage(state, msg);
                    childIn.write(msg);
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
            MessageReader childReader = new MessageReader(child.getInputStream(), state.config().maxFrameBytes());
            byte[] msg;
            boolean inOversized = false;
            while ((msg = childReader.next()) != null) {
                if (childReader.partial()) {
                    if (!inOversized) state.noteOversizedFrame();
                    inOversized = !endsWithNewline(msg);
                    clientOut.write(msg);
                    clientOut.flush();
                    continue;
                }
                inOversized = false;
                clientOut.write(rewriteServerMessage(state, msg));
                clientOut.flush();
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
        err.println("Token columns cover the rewritten blocks only; other results passed through unchanged.");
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
        if (state.oversizedFrames() + state.oversizedBlocks() + state.expiredCalls() + state.droppedCalls() + state.cancelledCalls() > 0) {
            err.printf(Locale.US, "Passed through unchanged: %d oversized messages, %d oversized blocks, %d late responses, %d dropped and %d cancelled calls%n",
                    state.oversizedFrames(), state.oversizedBlocks(), state.expiredCalls(), state.droppedCalls(), state.cancelledCalls());
        }
        err.println("==============================");
    }

    /**
     * Parses CLI arguments for "mcp proxy [options] -- <server command...>".
     */
    public static ProxyConfig parseArgs(String[] args, PrintStream err) {
        int minChars = DEFAULT_MIN_CHARS;
        Set<String> exclude = new HashSet<>();
        EncodingType encoding = EncodingType.O200K_BASE;
        String encodingName = "o200k_base";
        boolean report = false;
        boolean dryRun = false;
        boolean sessionNote = true;
        boolean endMark = false;
        int maxResultChars = 0;
        boolean compact = false;
        int maxFrameBytes = DEFAULT_MAX_FRAME_BYTES;
        int maxBlockChars = DEFAULT_MAX_BLOCK_CHARS;
        int maxPending = DEFAULT_MAX_PENDING_CALLS;
        long pendingTtlMillis = DEFAULT_PENDING_TTL_MILLIS;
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
            } else if (arg.startsWith("--max-frame-bytes") || arg.startsWith("--max-block-chars")
                    || arg.startsWith("--max-pending") || arg.startsWith("--pending-ttl-seconds")) {
                String name = arg.contains("=") ? arg.substring(0, arg.indexOf('=')) : arg;
                String value;
                if (arg.contains("=")) value = arg.substring(arg.indexOf('=') + 1);
                else if (i + 1 < separatorIdx) value = args[++i];
                else { err.println("Error: Missing value for " + name); return null; }
                long n;
                try {
                    n = Long.parseLong(value);
                } catch (NumberFormatException e) {
                    n = -1;
                }
                if (n <= 0 || n > Integer.MAX_VALUE) {
                    err.println("Error: " + name + " needs a positive whole number: " + value);
                    return null;
                }
                switch (name) {
                    case "--max-frame-bytes" -> maxFrameBytes = (int) n;
                    case "--max-block-chars" -> maxBlockChars = (int) n;
                    case "--max-pending" -> maxPending = (int) n;
                    case "--pending-ttl-seconds" -> pendingTtlMillis = n * 1000L;
                    default -> {
                        err.println("Error: Unknown proxy option: " + arg);
                        printProxyHelp(err);
                        return null;
                    }
                }
            } else if (("--mode".equals(arg) && i + 1 < separatorIdx) || arg.startsWith("--mode=")) {
                String m = arg.startsWith("--mode=") ? arg.substring("--mode=".length()) : args[++i];
                if ("compact".equals(m)) {
                    compact = true;
                } else if ("readable".equals(m)) {
                    compact = false;
                } else {
                    err.println("Error: Unsupported mode: " + m + " (expected readable or compact)");
                    return null;
                }
            } else if ("--report".equals(arg)) {
                report = true;
            } else if ("--dry-run".equals(arg)) {
                dryRun = true;
            } else if ("--no-session-note".equals(arg)) {
                sessionNote = false;
            } else if ("--end-mark".equals(arg)) {
                endMark = true;
            } else if ("--max-result-chars".equals(arg) && i + 1 < separatorIdx || arg.startsWith("--max-result-chars=")) {
                String v = arg.startsWith("--max-result-chars=") ? arg.substring("--max-result-chars=".length()) : args[++i];
                if (!v.matches("\\d{1,9}")) {
                    err.println("Error: Invalid number for --max-result-chars: " + v);
                    return null;
                }
                maxResultChars = Integer.parseInt(v);
            } else if ("-h".equals(arg) || "--help".equals(arg) || "help".equals(arg)) {
                printProxyHelp(err);
                return null;
            } else {
                err.println("Error: Unknown proxy option: " + arg);
                printProxyHelp(err);
                return null;
            }
        }

        return new ProxyConfig(minChars, Collections.unmodifiableSet(exclude), encoding, encodingName, report, dryRun,
                Collections.unmodifiableList(serverCmd), maxFrameBytes, maxBlockChars, maxPending, pendingTtlMillis, compact,
                sessionNote, endMark, maxResultChars);
    }

    public static void printProxyHelp(PrintStream out) {
        out.println("JDogo MCP Optimization Proxy");
        out.println("Usage: jdogo mcp proxy [options] -- <server command> [args...]");
        out.println();
        out.println("Options:");
        out.println("  --min-chars <N>                Smallest JSON text to consider (default: 2000)");
        out.println("  --exclude <a,b>                Tool names never rewritten");
        out.println("  --mode <readable|compact>      readable (default): every value in full, best for models;");
        out.println("                                 compact: smallest, values as prefixes, differences, dictionaries");
        out.println("  --encoding <o200k_base|cl100k_base> Tokenizer encoding (default: o200k_base)");
        out.println("  --report                       Print tool savings report to stderr on exit");
        out.println("  --dry-run                      Measure and report but forward everything unchanged");
        out.println("  --no-session-note              Do not add the note about JDogo to the server's instructions");
        out.println("  --end-mark                     End each table with a line that gives its row count");
        out.println("  --max-result-chars <N>         Longest text sent for one result; a longer table is cut to its");
        out.println("                                 first rows and says so (default: 0, no limit)");
        out.println("  --max-frame-bytes <N>          Messages longer than this pass through unparsed (default: 8388608)");
        out.println("  --max-block-chars <N>          Text blocks longer than this are never rewritten (default: 1000000)");
        out.println("  --max-pending <N>              Most tool calls awaiting a response (default: 1024)");
        out.println("  --pending-ttl-seconds <N>      Responses later than this pass through unchanged (default: 600)");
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
