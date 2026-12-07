package com.jdogo.ai;

import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.ai.tokenizer.TokenCountResult;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sending data to a model and asking questions over it.
 *
 * <p>The stable calls are the same in every JDogo SDK:
 * <ul>
 *   <li>{@link #optimize(Object)} and {@link #optimize(Object, OptimizeOptions)}: the cheaper of JDogo and
 *       compact JSON, as an {@link OptimizeResult} with a {@link Receipt};</li>
 *   <li>{@link #onReceipt(java.util.function.Consumer)}: a listener for every receipt;</li>
 *   <li>{@link #ask(String, Object, LLMCaller)} and {@link #ask(String, Object, LLMCaller, AskOptions)}, with
 *       {@link AskResult}, {@link AskOptions} and {@link LLMCaller}.</li>
 * </ul>
 *
 * <p>Everything else here is {@link com.jdogo.api.Beta}: the 2.x comparison ({@link #analyze(Object)}), the
 * prompt helpers (instructions, {@code formatQueryPrompt}, count grounding) and the delegates to
 * {@link com.jdogo.ai.compute.JDogoCompute}. Beta names may change in a minor release. Encode and decode with
 * {@link com.jdogo.JDogo}.
 */
public final class JDogoAI {

    /** Concise, token-efficient instruction template for standard JDogo tables (~14 tokens). */
    @com.jdogo.api.Beta
    public static final String JDOGO_INSTRUCTION_CONCISE =
            "JDogo: '@' header (^P prefix, $S suffix), rows newline-separated, '~' null.";

    /** Concise instruction template for JDogo tables with dictionary encoding (~20 tokens). */
    @com.jdogo.api.Beta
    public static final String JDOGO_INSTRUCTION_DICT =
            "JDogo: '@' header (dictionary '@v1;v2' indexed 0,1..), rows newline-separated, '~' null.";

    /** Legacy descriptive instruction for backward compatibility. */
    @com.jdogo.api.Beta
    public static final String JDOGO_INSTRUCTION =
            "The following data is formatted in JDogo (compact tabular format): '@' specifies column headers, " +
            "rows are newline-separated, and '~' represents null.";

    @com.jdogo.api.Beta
    public record GroundedAnswer(Integer count, List<String> ids, boolean consistent) {}

    private static final Pattern COUNT_Q = Pattern.compile("\\bhow\\s+many\\b|^\\s*count\\b|\\b(?:total\\s+)?number\\s+of\\s+\\w+s\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_COUNT = Pattern.compile("\\b(?:phone|account|order|serial|tracking|reference|invoice|version|"
            + "street|house|room|seat|model|part|id)\\s+number\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALREADY_LISTS = Pattern.compile("\\b(?:list|enumerate|which|ids?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING = Pattern.compile("\\s*(?:respond|reply|answer)\\s+with\\s+only\\b[^.?!]*[.?!]?\\s*$", Pattern.CASE_INSENSITIVE);

    @com.jdogo.api.Beta
    public static boolean isCountQuestion(String q) {
        if (q == null) return false;
        return COUNT_Q.matcher(q).find() && !NOT_COUNT.matcher(q).find() && !ALREADY_LISTS.matcher(q).find();
    }

    @com.jdogo.api.Beta
    public static String ground(String q, String idCol) {
        if (q == null) return "";
        String qClean = TRAILING.matcher(q).replaceAll("").stripTrailing();
        if (!qClean.endsWith("?") && !qClean.endsWith(".")) {
            qClean += "?";
        }
        return qClean + " First list the " + idCol + " of every matching row, separated by commas. Then write a final line exactly: Count: <number>";
    }

    @com.jdogo.api.Beta
    public static GroundedAnswer parseGroundedAnswer(String text) {
        if (text == null) {
            return new GroundedAnswer(null, List.of(), false);
        }
        String t = text.replaceAll("[*`]", "");
        Matcher m = Pattern.compile("\\bcount\\s*[:=]\\s*(-?\\d+)\\b", Pattern.CASE_INSENSITIVE).matcher(t);
        Integer count = null;
        int lastStart = -1;
        while (m.find()) {
            count = Integer.parseInt(m.group(1));
            lastStart = m.start();
        }
        String head = (lastStart >= 0) ? t.substring(0, lastStart) : t;
        head = Pattern.compile("(?m)^\\s*[A-Za-z][\\w ]{0,40}:\\s*").matcher(head).replaceAll("");
        List<String> ids = new ArrayList<>();
        for (String s : head.split("[,\\n]")) {
            String trimmed = s.trim();
            if (trimmed.isEmpty()) continue;
            String clean = trimmed.replaceAll("^[ .:]+|[ .:]+$", "");
            if (trimmed.length() <= 64 && !clean.contains(" ")) {
                ids.add(trimmed);
            }
        }
        boolean consistent = count != null && count == new HashSet<>(ids).size();
        return new GroundedAnswer(count, Collections.unmodifiableList(ids), consistent);
    }

    @com.jdogo.api.Beta
    public static String findIdColumn(Object data, String idColumn) {
        if (!(data instanceof List<?> list) || list.isEmpty() || !(list.get(0) instanceof Map<?, ?> firstRow)) {
            if (idColumn != null) {
                throw new IllegalArgumentException("id_column '" + idColumn + "' not found in data");
            }
            return null;
        }
        Set<String> colNames = new LinkedHashSet<>();
        for (Object key : firstRow.keySet()) {
            if (key != null) colNames.add(key.toString());
        }
        if (idColumn != null) {
            if (!colNames.contains(idColumn)) {
                throw new IllegalArgumentException("id_column '" + idColumn + "' not found in data");
            }
            return idColumn;
        }
        for (String col : colNames) {
            String lower = col.toLowerCase(Locale.ROOT);
            if (lower.equals("id") || lower.endsWith("_id") || col.endsWith("Id")) {
                Set<String> seen = new HashSet<>();
                boolean valid = true;
                for (Object rowObj : list) {
                    if (!(rowObj instanceof Map<?, ?> rowMap)) {
                        valid = false;
                        break;
                    }
                    Object val = rowMap.get(col);
                    if (val == null || (val instanceof String s && s.isEmpty())
                            || (val instanceof Double d && d.isNaN()) || (val instanceof Float f && f.isNaN())) {
                        valid = false;
                        break;
                    }
                    String strVal = String.valueOf(val);
                    if (!seen.add(strVal)) {
                        valid = false;
                        break;
                    }
                }
                if (valid && seen.size() == list.size()) {
                    return col;
                }
            }
        }
        return null;
    }

    @com.jdogo.api.Beta
    public static String formatQueryPrompt(String question, Object data) {
        return formatQueryPrompt(question, data, null);
    }

    @com.jdogo.api.Beta
    public static String formatQueryPrompt(String question, Object data, OptimizationOptions options) {
        OptimizationOptions opts = options != null ? options : OptimizationOptions.builder().build();
        String body = DocCodec.encodeLegibleKeys(data, question);
        int rows = OptimizationResult.tableRows(body);
        String qToUse = question != null ? question.strip() : "";
        if (opts.groundCounts() && isCountQuestion(qToUse) && rows > 0 && rows <= opts.groundMaxRows()) {
            String chosenId = findIdColumn(data, opts.idColumn());
            if (chosenId != null) {
                qToUse = ground(qToUse, chosenId);
            }
        } else if (opts.idColumn() != null && data instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> m) {
            if (!m.containsKey(opts.idColumn())) {
                throw new IllegalArgumentException("id_column '" + opts.idColumn() + "' not found in data");
            }
        }
        if (opts.plainCsv() && isPlainTable(body)) {
            return "Data:\n" + body.substring(1) + "\n\nQuestion: " + (qToUse.isEmpty() ? question : qToUse);
        }
        return OptimizationResult.layoutCounted(instructionFor(body), body, qToUse.isEmpty() ? question : qToUse,
                opts.numberRows());
    }

    /**
     * Plain-language instruction that explains only the header features the payload actually uses.
     * Live traces showed reasoning models spending hundreds of tokens decoding the terse
     * "^P prefix, $S suffix" line and misaligning columns when a constant column ("col=V")
     * was present but unexplained.
     */
    /**
     * The concise instruction, naming only the features the payload uses. On small tables the fixed
     * 22-token line (prefix, suffix and null markers whether present or not) was larger than the
     * payload's whole saving over TOON. Headers with other markers keep the full concise line.
     */
    @com.jdogo.api.Beta
    public static String conciseInstructionFor(String payload) {
        if (payload == null || !payload.startsWith("@") || payload.startsWith("@:")) return JDOGO_INSTRUCTION_CONCISE;
        int nl = payload.indexOf('\n');
        String header = nl < 0 ? payload.substring(1) : payload.substring(1, nl);
        if (header.startsWith("{}") || header.startsWith("[]")) return JDOGO_INSTRUCTION_CONCISE;
        for (int i = 0; i < header.length(); i++) {
            char ch = header.charAt(i);
            if (ch == '+' || ch == '=' || ch == '{' || ch == '[' || ch == '"' || ch == '@' || ch == ';' || ch == '?') return JDOGO_INSTRUCTION_CONCISE;
        }
        boolean pfx = header.indexOf('^') >= 0, sfx = header.indexOf('$') >= 0;
        String body = nl < 0 ? "" : payload.substring(nl + 1);
        boolean nulls = body.startsWith("~,") || body.startsWith("~\n") || body.equals("~") || body.contains(",~,")
                || body.contains(",~\n") || body.contains("\n~,") || body.contains("\n~\n") || body.endsWith(",~") || body.endsWith("\n~");
        if (pfx && sfx && nulls) return JDOGO_INSTRUCTION_CONCISE;
        return "JDogo: '@' header" + (pfx && sfx ? " (^P prefix, $S suffix)" : pfx ? " (^P prefix)" : sfx ? " ($S suffix)" : "")
                + ", rows newline-separated" + (nulls ? ", '~' null." : ".");
    }

    @com.jdogo.api.Beta
    public static String instructionFor(String payload) {
        if (payload == null || payload.isEmpty() || payload.charAt(0) != '@') return JDOGO_INSTRUCTION_CONCISE;
        if (payload.startsWith("@:")) {
            int nl0 = payload.indexOf('\n');
            String cols = nl0 < 0 ? payload.substring(2) : payload.substring(2, nl0);
            int rows = 0;
            for (int i = 0; i < payload.length(); i++) if (payload.charAt(i) == '\n') rows++;
            String lead = cols.isEmpty() ? "Each row lists" : "Each row starts with " + cols.replace(",", ", ") + " (comma-separated), then lists";
            return "Data has " + countText(rows) + ", one per line after the '@:' header line. " + lead
                    + " only the other fields it has, as name=value separated by spaces; a field not listed is missing from that row."
                    + (payload.contains("=~") || payload.contains(",~") ? " '~' is null." : "");
        }
        int nl = payload.indexOf('\n');
        String header = nl < 0 ? payload.substring(1) : payload.substring(1, nl);
        String body = nl < 0 ? "" : payload.substring(nl + 1);
        if (header.contains(";") || header.contains("+")) {
            return header.contains(";") ? JDOGO_INSTRUCTION_DICT : JDOGO_INSTRUCTION_CONCISE;
        }
        boolean keyed = header.startsWith("{}");
        if (keyed) header = header.substring(2);
        List<HeaderSpec> specs;
        try {
            specs = parseHeader(header);
        } catch (RuntimeException e) {
            return JDOGO_INSTRUCTION_CONCISE;
        }
        boolean nulls = body.startsWith("~,") || body.contains(",~,") || body.contains(",~\n")
                || body.contains("\n~,") || body.endsWith(",~");
        int rows = 0;
        boolean empty = false;
        for (String line : body.split("\n")) {
            if (!line.isEmpty()) rows++;
            if (line.startsWith(",") || line.endsWith(",") || line.contains(",,")) empty = true;
        }
        List<String> cells = new ArrayList<>(), notes = new ArrayList<>();
        boolean nested = describe(specs, cells, notes);
        String rowsText = countText(rows);
        StringBuilder sb = new StringBuilder();
        if (nested) {
            // Live (DeepSeek V4.1 Flash, nested_orders): naming the cells in order cut output tokens 16%
            // (p = 0.002) against the generic 'col{a,b}' line, at the same input size.
            sb.append("Data is a table of ").append(rowsText).append(", one per line after the '@' header line. Each row's cells, in order: ")
                    .append(keyed ? "key, " : "").append(String.join(", ", cells)).append('.');
        } else {
            sb.append("Data is a CSV table of ").append(rowsText).append(": the first line (after '@') names the columns, then one row per line.");
            if (keyed) sb.append(" '@{}': each row starts with its key name.");
        }
        for (String n : notes) sb.append(' ').append(n);
        if (nulls) sb.append(" '~' is null.");
        if (empty) sb.append(" An empty cell means the row does not have that field.");
        return sb.toString();
    }

    static final String CONST_NOTE = "'col=V' means every row has value V; that column is not repeated in the rows.";

    /** One column spec of a JDogo table header, as written (affix and constant values unquoted). */
    static final class HeaderSpec {
        String raw, name, prefix, suffix, constValue;
        int kind; // 0 leaf, 1 object, 2 list of objects
        boolean wrapped;
        List<HeaderSpec> sub;
    }

    /**
     * Cells in row order plus one plain-language note per affix, constant, list and wrapped column.
     * Concrete notes ("Header 'email$@corp.example' is column email: add '@corp.example' after each
     * value.") replace the abstract 'col$S' line, which live traces showed models puzzling over.
     * Returns true when the header has nested columns.
     */
    /**
     * "all N rows (the complete result...)": told only "N rows", a model that cannot count the lines by eye takes the
     * table for a summary or a cut-off page and fetches again (Qwen3.8 Flash, 5 of 5 fetch runs; agent benchmark).
     */
    static String countText(int rows) {
        return rows < 2 ? rows + (rows == 1 ? " row" : " rows") : "all " + rows + " rows (the complete result; nothing was left out)";
    }

    static boolean describe(List<HeaderSpec> specs, List<String> cells, List<String> notes) {
        return describe(specs, cells, notes, "", "");
    }

    /**
     * Columns of a flattened object are named by their path (head.ref, base.ref), and each list or wrapped object
     * is described before the lists inside it: bare names made "ref, sha, ref, sha" ambiguous, and inner-first
     * notes described a nested list before its parent. {@code rel} is the path inside the row or list entry (cell
     * names), {@code abs} the path from the row (note names).
     */
    static boolean describe(List<HeaderSpec> specs, List<String> cells, List<String> notes, String rel, String abs) {
        boolean nested = false;
        for (HeaderSpec s : specs) {
            if (s.constValue != null) {
                // The generic line, once: naming the column ("every row has warehouse WH-NORTH") did not
                // help (DeepSeek output +11% on inventory3, p = 0.19), while naming affix columns cut it 32%.
                if (!notes.contains(CONST_NOTE)) notes.add(CONST_NOTE);
                continue;
            }
            if (s.kind == 1 && !s.wrapped) {
                nested = true;
                describe(s.sub, cells, notes, rel + s.name + ".", abs + s.name + ".");
                continue;
            }
            String path = abs + s.name;
            String name = rel + s.name;
            cells.add(name.contains(",") ? "\"" + name + "\"" : name);
            if (s.kind == 1 || s.kind == 2) {
                nested = true;
                List<String> sub = new ArrayList<>();
                List<String> inner = new ArrayList<>();
                describe(s.sub, sub, inner, "", path + ".");
                notes.add(s.kind == 1 ? path + " is written as (" + String.join(",", sub) + "), left empty when missing."
                        : path + " is a list in [ ] with one entry per ';'; each entry is "
                        + (s.wrapped ? "(" + String.join(",", sub) + ") or ~" : String.join(",", sub)) + ".");
                for (String n : inner) if (!n.equals(CONST_NOTE) || !notes.contains(n)) notes.add(n);
            } else if (s.prefix != null || s.suffix != null) {
                // Describe the column, not a task: told to "add" text, some models narrate doing it instead of answering.
                String what = s.prefix != null && s.suffix != null ? "starts with '" + s.prefix + "' and ends with '" + s.suffix + "'"
                        : s.prefix != null ? "starts with '" + s.prefix + "'" : "ends with '" + s.suffix + "'";
                notes.add("In column " + path + " (header '" + s.raw + "'), every value " + what + "; the rows leave that part out.");
            }
        }
        return nested;
    }

    static List<HeaderSpec> parseHeader(String h) {
        int[] p = {0};
        List<HeaderSpec> out = parseSpecs(h, p, false);
        if (p[0] != h.length()) throw new IllegalArgumentException("unbalanced header");
        return out;
    }

    private static List<HeaderSpec> parseSpecs(String h, int[] p, boolean inner) {
        List<HeaderSpec> out = new ArrayList<>();
        while (p[0] < h.length()) {
            HeaderSpec s = new HeaderSpec();
            int start = p[0];
            int e = scanHeaderValue(h, p[0], "{[?^$=,");
            s.name = unquoteHeader(h.substring(p[0], e));
            p[0] = e;
            if (p[0] < h.length() && (h.charAt(p[0]) == '{' || h.startsWith("?{", p[0]))) {
                s.kind = 1;
                s.wrapped = h.charAt(p[0]) == '?';
                p[0] += s.wrapped ? 2 : 1;
                s.sub = parseSpecs(h, p, true);
            } else if (h.startsWith("[]", p[0])) {
                s.kind = 2;
                p[0] += 2;
                if (p[0] < h.length() && h.charAt(p[0]) == '?') { s.wrapped = true; p[0]++; }
                if (p[0] >= h.length() || h.charAt(p[0]) != '{') throw new IllegalArgumentException("list spec without fields");
                p[0]++;
                s.sub = parseSpecs(h, p, true);
            } else {
                if (p[0] < h.length() && h.charAt(p[0]) == '=') {
                    e = scanHeaderValue(h, p[0] + 1, ",");
                    s.constValue = unquoteHeader(h.substring(p[0] + 1, e));
                    p[0] = e;
                }
                if (p[0] < h.length() && h.charAt(p[0]) == '^') {
                    e = scanHeaderValue(h, p[0] + 1, "$,");
                    s.prefix = unquoteHeader(h.substring(p[0] + 1, e));
                    p[0] = e;
                }
                if (p[0] < h.length() && h.charAt(p[0]) == '$') {
                    e = scanHeaderValue(h, p[0] + 1, ",");
                    s.suffix = unquoteHeader(h.substring(p[0] + 1, e));
                    p[0] = e;
                }
            }
            s.raw = h.substring(start, p[0]);
            out.add(s);
            if (p[0] >= h.length()) break;
            char c = h.charAt(p[0]);
            if (c == ',') { p[0]++; continue; }
            if (c == '}' && inner) { p[0]++; return out; }
            throw new IllegalArgumentException("unexpected '" + c + "' in header");
        }
        if (inner) throw new IllegalArgumentException("missing '}' in header");
        return out;
    }

    /** End of a header token: the first stop character outside quotes and brackets, or a closing bracket. */
    private static int scanHeaderValue(String h, int p, String stops) {
        int depth = 0;
        while (p < h.length()) {
            char c = h.charAt(p);
            if (c == '"') {
                p++;
                while (p < h.length() && h.charAt(p) != '"') { if (h.charAt(p) == '\\') p++; p++; }
                p++;
                continue;
            }
            if (c == '[' || c == '{' || c == '(') {
                if (depth == 0 && stops.indexOf(c) >= 0) return p;
                depth++;
            } else if (c == ']' || c == '}' || c == ')') {
                if (depth == 0) return p;
                depth--;
            } else if (depth == 0 && stops.indexOf(c) >= 0) {
                return p;
            }
            p++;
        }
        return p;
    }

    private static String unquoteHeader(String s) {
        if (s.length() >= 2 && s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"') {
            return s.substring(1, s.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return s;
    }

    /**
     * True when a JDogo payload is a plain table that reads the same as RFC 4180 CSV once the leading
     * '@' is dropped: a header of plain names, and rows with exactly that many cells, none empty, null
     * ('~') or quoted. Such a table needs no format instruction.
     */
    @com.jdogo.api.Beta
    public static boolean isPlainTable(String payload) {
        if (payload == null || payload.length() < 2 || payload.charAt(0) != '@') return false;
        int nl = payload.indexOf('\n');
        if (nl < 0) return false;
        String header = payload.substring(1, nl);
        if (header.isEmpty() || header.startsWith(",") || header.endsWith(",") || header.contains(",,")) return false;
        int cols = 1;
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (c == ',') { cols++; continue; }
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.')) return false;
        }
        int lineStart = nl + 1;
        while (lineStart <= payload.length()) {
            int end = payload.indexOf('\n', lineStart);
            if (end < 0) end = payload.length();
            String line = payload.substring(lineStart, end);
            if (line.isEmpty() || line.indexOf('"') >= 0 || line.indexOf('\\') >= 0) return false;
            int cells = 1, cellStart = 0;
            for (int i = 0; i <= line.length(); i++) {
                if (i == line.length() || line.charAt(i) == ',') {
                    String cell = line.substring(cellStart, i);
                    if (cell.isEmpty() || cell.equals("~")) return false;
                    if (i < line.length()) cells++;
                    cellStart = i + 1;
                }
            }
            if (cells != cols) return false;
            lineStart = end + 1;
        }
        return true;
    }

    /** Decodes an AUTO payload: plain CSV (see {@link #isPlainTable}) or any JDogo text. */
    @com.jdogo.api.Beta
    public static Object decodePayload(String rawPayload) {
        if (rawPayload != null && !rawPayload.isEmpty() && isPlainTable("@" + rawPayload)) {
            return DocCodec.decode("@" + rawPayload);
        }
        return DocCodec.decode(rawPayload);
    }

    private static final JDogoMapper JSON_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());
    private static final JDogoMapper COMPACT_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

    private JDogoAI() {}

    private static final com.jdogo.ai.optimizer.JDogoOptimizer DEFAULT_OPTIMIZER = OptimizeOptions.DEFAULT.toOptimizer();

    /**
     * The cheaper of JDogo and compact JSON for sending {@code data} to a model, with a {@link Receipt}.
     * JDogo is charged its text plus the instruction a model needs to read it, and is only offered if it
     * decodes back to {@code data}. Same rules and receipt as {@code optimize} in every JDogo SDK.
     */
    public static OptimizeResult optimize(Object data) {
        return toResult(DEFAULT_OPTIMIZER.optimize(data));
    }

    /** {@link #optimize(Object)} with options: formats to measure, tokenizer, token budget. */
    public static OptimizeResult optimize(Object data, OptimizeOptions options) {
        if (options == null || options.equals(OptimizeOptions.DEFAULT)) return optimize(data);
        return toResult(options.toOptimizer().optimize(data));
    }

    private static OptimizeResult toResult(com.jdogo.ai.optimizer.OptimizedPayload p) {
        return new OptimizeResult(p.content(), Receipt.fromMap(p.receipt()));
    }

    /**
     * Calls {@code listener} with the receipt after every {@code optimize}, for logging and metrics. A listener
     * that throws is logged as a warning and never breaks {@code optimize}. Close the handle to remove it.
     *
     * <pre>{@code
     * AutoCloseable stop = JDogoAI.onReceipt(r -> log.info("jdogo {} saved {} tokens", r.chosen(), r.savedTokens()));
     * }</pre>
     */
    public static AutoCloseable onReceipt(java.util.function.Consumer<Receipt> listener) {
        java.util.Objects.requireNonNull(listener, "listener");
        return com.jdogo.ai.optimizer.JDogoOptimizer.onReceipt(m -> listener.accept(Receipt.fromMap(m)));
    }

    /**
     * Measures every candidate format (compact, typed, adaptive, JSON) with its instruction, and returns the
     * detailed comparison and the prompt helpers ({@link OptimizationResult#formatPrompt(String)}). For sending
     * data, {@link #optimize(Object)} is the stable call.
     */
    @com.jdogo.api.Beta
    public static OptimizationResult analyze(Object data) {
        return analyze(data, OptimizationOptions.builder().build());
    }

    /** {@link #analyze(Object)} with options. */
    @com.jdogo.api.Beta
    public static OptimizationResult analyze(Object data, OptimizationOptions options) {
        if (options == null) {
            options = OptimizationOptions.builder().build();
        }

        // 1. Compact JSON baseline (production compact minified JSON)
        String jsonPayload = JSON_MAPPER.encode(data);
        byte[] jsonBytes = jsonPayload.getBytes(StandardCharsets.UTF_8);
        TokenCountResult jsonTokenRes = ModelTokenizer.countTokensForModel(jsonPayload, options.model());
        int baseTokens = jsonTokenRes.tokenCount();
        int baseBytes = jsonBytes.length;

        String chosenId = null;
        if (options.groundCounts() || options.idColumn() != null) {
            chosenId = findIdColumn(data, options.idColumn());
        }

        if (data == null) {
            return new OptimizationResult(
                    FormatMode.JSON,
                    jsonPayload,
                    baseBytes,
                    baseBytes,
                    baseTokens,
                    baseTokens,
                    0,
                    0,
                    0.0,
                    jsonTokenRes.method(),
                    0L,
                    "Input is null"
            );
        }

        // 2. Forced JSON mode
        if (options.mode() == OptimizationMode.FORCE_JSON) {
            return new OptimizationResult(
                    FormatMode.JSON,
                    jsonPayload,
                    baseBytes,
                    baseBytes,
                    baseTokens,
                    baseTokens,
                    0,
                    0,
                    0.0,
                    jsonTokenRes.method(),
                    0L,
                    "Forced JSON format"
            );
        }

        // 3. Candidate Evaluation for JDogo
        Map<String, OptimizationResult.CandidateMetric> candidateMetrics = new LinkedHashMap<>();
        long startNs = System.nanoTime();

        // Candidate A: JDogo Standard (fast structural schema hoisting, no dictionary indirection, raw CSV)
        String standardPayload = DocCodec.encodeStandard(data);
        long tStandard = System.nanoTime() - startNs;
        int standardRawTokens = ModelTokenizer.countTokensForModel(standardPayload, options.model()).tokenCount();
        String standardInstr = options.includeFormatInstructions()
                ? (options.mode() == OptimizationMode.AUTO ? instructionFor(standardPayload) : JDOGO_INSTRUCTION_CONCISE) : "";
        int standardInstrTokens = standardInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(standardInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_STANDARD", new OptimizationResult.CandidateMetric(
                "JDOGO_STANDARD", standardRawTokens, standardInstrTokens,
                standardRawTokens + standardInstrTokens,
                standardPayload.getBytes(StandardCharsets.UTF_8).length, tStandard
        ));

        // Candidate B: JDogo Legible (strips affixes from identifier columns too). AUTO never ships it
        // (it cost lookup accuracy live), so it is only encoded when explicitly forced.
        String legiblePayload = null;
        int legibleRawTokens = 0;
        String legibleInstr = options.includeFormatInstructions() ? JDOGO_INSTRUCTION_CONCISE : "";
        int legibleInstrTokens = 0;
        if (options.mode() == OptimizationMode.FORCE_JDOGO_LEGIBLE) {
            long tLegibleStart = System.nanoTime();
            legiblePayload = DocCodec.encodeLegible(data);
            long tLegible = System.nanoTime() - tLegibleStart;
            legibleRawTokens = ModelTokenizer.countTokensForModel(legiblePayload, options.model()).tokenCount();
            legibleInstrTokens = legibleInstr.isEmpty() ? 0 :
                    ModelTokenizer.countTokensForModel(legibleInstr, options.model()).tokenCount();
            candidateMetrics.put("JDOGO_LEGIBLE", new OptimizationResult.CandidateMetric(
                    "JDOGO_LEGIBLE", legibleRawTokens, legibleInstrTokens,
                    legibleRawTokens + legibleInstrTokens,
                    legiblePayload.getBytes(StandardCharsets.UTF_8).length, tLegible
            ));
        }

        // Candidate B2: JDogo Legible-Keys (Legible, but identifier columns keep their full values).
        // AUTO uses this one: stripping key prefixes (TX_100042 -> 100042) cost lookup accuracy in live runs.
        long tKeysStart = System.nanoTime();
        String legibleKeysPayload = DocCodec.encodeLegibleKeys(data, options.question());
        long tKeys = System.nanoTime() - tKeysStart;
        int legibleKeysRawTokens = ModelTokenizer.countTokensForModel(legibleKeysPayload, options.model()).tokenCount();
        String legibleKeysInstr = options.includeFormatInstructions() ? instructionFor(legibleKeysPayload) : "";
        int legibleKeysInstrTokens = legibleKeysInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(legibleKeysInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_LEGIBLE_KEYS", new OptimizationResult.CandidateMetric(
                "JDOGO_LEGIBLE_KEYS", legibleKeysRawTokens, legibleKeysInstrTokens,
                legibleKeysRawTokens + legibleKeysInstrTokens,
                legibleKeysPayload.getBytes(StandardCharsets.UTF_8).length, tKeys
        ));

        // Candidate C: JDogo Optimized (calibrated dictionary, delta, and leaf optimization)
        long tOptStart = System.nanoTime();
        String optimizedPayload = DocCodec.encodeOptimized(data);
        long tOpt = System.nanoTime() - tOptStart;
        int optRawTokens = ModelTokenizer.countTokensForModel(optimizedPayload, options.model()).tokenCount();
        // Read dictionary / prefix use from the header instead of compiling the schema a second time.
        boolean hasDict = false;
        boolean hasPrefix = false;
        int nl = optimizedPayload.indexOf('\n');
        if (optimizedPayload.startsWith("@") && nl > 0) {
            String header = optimizedPayload.substring(1, nl);
            if (header.startsWith("{}") || header.startsWith("=") || header.startsWith("[]")) header = header.substring(header.startsWith("=") ? 1 : 2);
            for (String spec : header.split(",")) {
                for (int i = 0; i < spec.length(); i++) {
                    char c = spec.charAt(i);
                    if (c == '@') { hasDict = true; break; }
                    if (c == '^') { hasPrefix = true; break; }
                    if (c == '$' || c == '=' || c == '+' || c == '{' || c == '[' || c == '"') break;
                }
            }
        }
        String optInstr = options.includeFormatInstructions() ?
                (hasDict ? JDOGO_INSTRUCTION_DICT : conciseInstructionFor(optimizedPayload)) : "";
        int optInstrTokens = optInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(optInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_OPTIMIZED", new OptimizationResult.CandidateMetric(
                "JDOGO_OPTIMIZED", optRawTokens, optInstrTokens,
                optRawTokens + optInstrTokens,
                optimizedPayload.getBytes(StandardCharsets.UTF_8).length, tOpt
        ));

        long totalLatencyNs = System.nanoTime() - startNs;

        // Selection Logic based on Mode & Objective
        String selectedPayload;
        String selectedInstr;
        int selectedRawTokens;
        int selectedInstrTokens;
        FormatMode selectedFormat = FormatMode.COMPACT;
        String strategyName;

        if (options.mode() == OptimizationMode.FORCE_JDOGO_STANDARD) {
            selectedPayload = standardPayload;
            selectedInstr = standardInstr;
            selectedRawTokens = standardRawTokens;
            selectedInstrTokens = standardInstrTokens;
            strategyName = "JDOGO_STANDARD";
        } else if (options.mode() == OptimizationMode.FORCE_JDOGO_LEGIBLE) {
            selectedPayload = legiblePayload;
            selectedInstr = legibleInstr;
            selectedRawTokens = legibleRawTokens;
            selectedInstrTokens = legibleInstrTokens;
            strategyName = "JDOGO_LEGIBLE";
        } else if (options.mode() == OptimizationMode.FORCE_JDOGO || options.mode() == OptimizationMode.FORCE_JDOGO_DICTIONARY
                || options.mode() == OptimizationMode.FORCE_JDOGO_NUMERIC) {
            selectedPayload = optimizedPayload;
            selectedInstr = optInstr;
            selectedRawTokens = optRawTokens;
            selectedInstrTokens = optInstrTokens;
            strategyName = "JDOGO_OPTIMIZED";
        } else {
            // Mode is AUTO
            int estimatedRowCount = 0;
            if (data instanceof Collection<?> c) {
                estimatedRowCount = c.size();
            } else if (data instanceof Object[] a) {
                estimatedRowCount = a.length;
            } else if (data instanceof Map<?, ?> m) {
                if (m.size() == 1 && m.values().iterator().next() instanceof Map<?, ?> innerMap) {
                    estimatedRowCount = innerMap.size();
                } else if (m.size() == 1 && m.values().iterator().next() instanceof Collection<?> innerColl) {
                    estimatedRowCount = innerColl.size();
                } else {
                    estimatedRowCount = m.size();
                }
            }

            AccuracyRiskEstimator.RiskAssessment assessment = AccuracyRiskEstimator.assess(estimatedRowCount, optimizedPayload, options.model(), hasDict, hasPrefix);

            boolean isConservativeAccuracyFirst = options.policy() == OptimizationPolicy.ACCURACY_FIRST
                    || options.objective() == OptimizationObjective.ACCURACY_FIRST;

            // In ACCURACY_FIRST:
            // 1. Any enterprise/multi-row table (>= 20 rows) with dictionary indirection is barred.
            // 2. Any model with riskLevel != LOW is barred from dictionary indirection.
            // 3. Any unvalidated/unknown model defaults strictly to JDogo Standard or JSON.
            // 4. Efficiency Invariant: Never select Optimized if total tokens >= Standard Columnar.
            boolean accuracyRisk = isConservativeAccuracyFirst && (
                    assessment.riskLevel() != AccuracyRiskEstimator.RiskLevel.LOW
                    || estimatedRowCount >= 20
                    || AccuracyRiskEstimator.isUnvalidatedModel(options.model())
            );

            int totalStandard = standardRawTokens + standardInstrTokens;
            int totalLegible = legibleKeysRawTokens + legibleKeysInstrTokens;
            int totalOpt = optRawTokens + optInstrTokens;

            // Efficiency Invariant: Never select Optimized if total prompt tokens are >= Legible/Standard Columnar
            boolean optMoreEfficient = totalOpt < totalLegible && totalOpt < totalStandard;

            if (options.objective() == OptimizationObjective.MAX_THROUGHPUT || accuracyRisk || !optMoreEfficient) {
                // In MAX_THROUGHPUT, conservative ACCURACY_FIRST, or when dictionary declarations negate token savings:
                // Use key-preserving Legible JDogo: affix/constant hoisting on non-key columns, identifiers kept verbatim
                // Record lines ('@:') are chosen for wide sparse tables on accuracy grounds even though
                // they are longer than the sparse CSV table; keep them.
                if (totalLegible <= totalStandard || legibleKeysPayload.startsWith("@:")) {
                    selectedPayload = legibleKeysPayload;
                    selectedInstr = legibleKeysInstr;
                    selectedRawTokens = legibleKeysRawTokens;
                    selectedInstrTokens = legibleKeysInstrTokens;
                    strategyName = "JDOGO_LEGIBLE_KEYS";
                } else {
                    selectedPayload = standardPayload;
                    selectedInstr = standardInstr;
                    selectedRawTokens = standardRawTokens;
                    selectedInstrTokens = standardInstrTokens;
                    strategyName = "JDOGO_STANDARD";
                }
            } else {
                // Only allowed when explicitly opted into COMPRESSION_FIRST, or on verified small cohorts with low risk
                selectedPayload = optimizedPayload;
                selectedInstr = optInstr;
                selectedRawTokens = optRawTokens;
                selectedInstrTokens = optInstrTokens;
                strategyName = "JDOGO_OPTIMIZED";
            }

            if (options.plainCsv() && !selectedInstr.isEmpty() && isPlainTable(selectedPayload)) {
                String csv = selectedPayload.substring(1);
                int csvTokens = ModelTokenizer.countTokensForModel(csv, options.model()).tokenCount();
                candidateMetrics.put("PLAIN_CSV", new OptimizationResult.CandidateMetric(
                        "PLAIN_CSV", csvTokens, 0, csvTokens, csv.getBytes(StandardCharsets.UTF_8).length, 0L));
                if (csvTokens < selectedRawTokens + selectedInstrTokens) {
                    selectedPayload = csv;
                    selectedInstr = "";
                    selectedRawTokens = csvTokens;
                    selectedInstrTokens = 0;
                    strategyName = "PLAIN_CSV";
                }
            }

            int netTokens = baseTokens - (selectedRawTokens + selectedInstrTokens);
            // Automatic fallback to JSON if net savings are negative
            if (netTokens <= 0) {
                return fallbackJson(jsonPayload, baseTokens, baseBytes, jsonTokenRes,
                        String.format(Locale.US, "Auto selected JSON: format instructions overhead (%d tokens) negated payload token savings (%d vs %d JSON)",
                                selectedInstrTokens, selectedRawTokens, baseTokens),
                        options, chosenId);
            }
        }

        int netSavings = baseTokens - (selectedRawTokens + selectedInstrTokens);
        double netSavingsPct = baseTokens > 0 ? (netSavings / (double) baseTokens) * 100.0 : 0.0;

        String finalPayload = selectedInstr.isEmpty() ? selectedPayload :
                selectedInstr + "\n\n" + selectedPayload;

        String explanation = String.format(Locale.US,
                "Selected %s (%s): %d tokens + %d instruction tokens vs %d JSON tokens (%+.1f%% net savings)",
                selectedFormat, strategyName, selectedRawTokens, selectedInstrTokens, baseTokens, netSavingsPct);

        return new OptimizationResult(
                selectedFormat,
                finalPayload,
                baseBytes,
                finalPayload.getBytes(StandardCharsets.UTF_8).length,
                baseTokens,
                selectedRawTokens,
                selectedInstrTokens,
                netSavings,
                netSavingsPct,
                jsonTokenRes.method(),
                totalLatencyNs,
                explanation,
                candidateMetrics,
                selectedInstr,
                selectedPayload,
                options,
                chosenId
        );
    }

    private static OptimizationResult fallbackJson(String json, int tokens, int bytes, TokenCountResult tokenRes, String reason) {
        return fallbackJson(json, tokens, bytes, tokenRes, reason, null, null);
    }

    private static OptimizationResult fallbackJson(String json, int tokens, int bytes, TokenCountResult tokenRes, String reason, OptimizationOptions options, String chosenId) {
        return new OptimizationResult(
                FormatMode.JSON,
                json,
                bytes,
                bytes,
                tokens,
                tokens,
                0,
                0,
                0.0,
                tokenRes.method(),
                0L,
                reason,
                Map.of("JSON", new OptimizationResult.CandidateMetric("JSON", tokens, 0, tokens, bytes, 0L)),
                "",
                json,
                options,
                chosenId
        );
    }

    @com.jdogo.api.Beta
    public static final String COMPUTE_INSTRUCTION = com.jdogo.ai.compute.JDogoCompute.COMPUTE_INSTRUCTION;
    @com.jdogo.api.Beta
    public static final String COMPUTE_ROUTING_INSTRUCTION = com.jdogo.ai.compute.JDogoCompute.COMPUTE_ROUTING_INSTRUCTION;

    @com.jdogo.api.Beta
    public static com.jdogo.ai.compute.JDogoCompute.ComputeResult runCompute(String expr, Object data) {
        return com.jdogo.ai.compute.JDogoCompute.runCompute(expr, data);
    }

    @com.jdogo.api.Beta
    public static String parseComputeAnswer(String text) {
        return com.jdogo.ai.compute.JDogoCompute.parseComputeAnswer(text);
    }

    @com.jdogo.api.Beta
    public static boolean isNeedRows(String text) {
        return com.jdogo.ai.compute.JDogoCompute.isNeedRows(text);
    }

    @com.jdogo.api.Beta
    public static String formatComputePrompt(String question, Object data, String view) {
        return com.jdogo.ai.compute.JDogoCompute.formatComputePrompt(question, data, view);
    }

    @com.jdogo.api.Beta
    public static String formatRoutingPrompt(String question, Object data) {
        return com.jdogo.ai.compute.JDogoCompute.formatRoutingPrompt(question, data);
    }

    @com.jdogo.api.Beta
    public static boolean isGroupByQuery(String expr) {
        return com.jdogo.ai.compute.JDogoCompute.isGroupByQuery(expr);
    }

    public record AskResult(
            Object answer,
            String route,
            String expression,
            Map<String, Integer> tokens,
            boolean fallbackUsed,
            String fallbackReason,
            String rawReply,
            List<Object> rowRefs,
            String check,
            int matchedRows
    ) {
        public AskResult(
                Object answer,
                String route,
                String expression,
                Map<String, Integer> tokens,
                boolean fallbackUsed,
                String fallbackReason,
                String rawReply
        ) {
            this(answer, route, expression, tokens, fallbackUsed, fallbackReason, rawReply, Collections.emptyList(), null, 0);
        }
    }

    /** The independent check reported as AskResult.check; see JDogoCompute.verifyResult. */
    private static String verifyComputeResult(String expr, Object data, Object compVal) {
        return com.jdogo.ai.compute.JDogoCompute.verifyResult(expr, data, compVal);
    }

    @FunctionalInterface
    public interface LLMCaller {
        Object call(String prompt);
    }

    private static Map.Entry<String, Map<String, Integer>> unpackLlmResponse(Object resp) {
        if (resp == null) {
            return Map.entry("", Collections.emptyMap());
        }
        if (resp instanceof String s) {
            return Map.entry(s.trim(), Collections.emptyMap());
        }
        String content = "";
        Map<String, Integer> tokens = new LinkedHashMap<>();
        if (resp instanceof Map<?, ?> m) {
            Object c = m.get("content");
            if (c == null) c = m.get("text");
            if (c == null) c = m.get("answer");
            if (c == null && m.get("choices") instanceof List<?> choices && !choices.isEmpty()) {
                Object first = choices.get(0);
                if (first instanceof Map<?, ?> firstMap && firstMap.get("message") instanceof Map<?, ?> msg) {
                    c = msg.get("content");
                }
            }
            content = c != null ? c.toString().trim() : m.toString().trim();

            Object tok = m.get("tokens");
            if (tok == null) tok = m.get("usage");
            if (tok instanceof Map<?, ?> tokMap) {
                for (Map.Entry<?, ?> entry : tokMap.entrySet()) {
                    if (entry.getValue() instanceof Number n) {
                        tokens.put(entry.getKey().toString(), n.intValue());
                    }
                }
            } else if (tok instanceof Number n) {
                tokens.put("total_tokens", n.intValue());
            }
        } else {
            content = resp.toString().trim();
        }
        return Map.entry(content, Collections.unmodifiableMap(tokens));
    }

    private static Map<String, Integer> mergeTokens(Map<String, Integer> t1, Map<String, Integer> t2) {
        if ((t1 == null || t1.isEmpty()) && (t2 == null || t2.isEmpty())) {
            return Collections.emptyMap();
        }
        Map<String, Integer> merged = new LinkedHashMap<>();
        if (t1 != null) {
            for (Map.Entry<String, Integer> e : t1.entrySet()) {
                merged.put(e.getKey(), merged.getOrDefault(e.getKey(), 0) + e.getValue());
            }
        }
        if (t2 != null) {
            for (Map.Entry<String, Integer> e : t2.entrySet()) {
                merged.put(e.getKey(), merged.getOrDefault(e.getKey(), 0) + e.getValue());
            }
        }
        return Collections.unmodifiableMap(merged);
    }

    /**
     * Options for {@link #ask(String, Object, LLMCaller, AskOptions)}.
     *
     * @param fallbackEnabled let the model read the rows when it cannot write an expression (default true)
     * @param allowGroupBy    allow group-by, top N, rank, percent and median expressions (default false)
     */
    public record AskOptions(boolean fallbackEnabled, boolean allowGroupBy) {
        /** Fallback on, group-by off. */
        public static final AskOptions DEFAULT = new AskOptions(true, false);

        public AskOptions withFallback(boolean enabled) {
            return new AskOptions(enabled, allowGroupBy);
        }

        public AskOptions withGroupBy(boolean allowed) {
            return new AskOptions(fallbackEnabled, allowed);
        }
    }

    /**
     * Answers {@code question} over {@code data}: the model writes a short expression, JDogo computes the answer
     * over every row and checks it with a second, independent evaluator. Same pipeline as {@code ask} in every
     * JDogo SDK.
     */
    public static AskResult ask(String question, Object data, LLMCaller llm) {
        return ask(question, data, llm, AskOptions.DEFAULT);
    }

    /** {@link #ask(String, Object, LLMCaller)} with options. */
    public static AskResult ask(String question, Object data, LLMCaller llm, AskOptions options) {
        AskOptions o = options == null ? AskOptions.DEFAULT : options;
        return askImpl(question, data, llm, o.fallbackEnabled(), o.allowGroupBy());
    }

    private static AskResult askImpl(String question, Object data, LLMCaller llm, boolean fallbackEnabled, boolean allowGroupBy) {
        AskFlow flow = AskFlow.start(question, data, new AskOptions(fallbackEnabled, allowGroupBy));
        while (!flow.done()) flow.reply(llm.call(flow.prompt()));
        return flow.result();
    }

    /**
     * {@link #ask} as steps, without calling the model itself: {@link #prompt()} is the next prompt to send,
     * {@link #reply(Object)} takes the model's answer, and once {@link #done()}, {@link #result()} is the
     * {@link AskResult}. There are one or two steps. For callers that reach the model asynchronously, such as
     * Kotlin's suspend {@code ask}; {@code JDogoAI.ask} is a loop over these steps and gives the same results.
     *
     * <pre>{@code
     * AskFlow flow = AskFlow.start(question, rows, AskOptions.DEFAULT);
     * while (!flow.done()) flow.reply(model.complete(flow.prompt()));
     * AskResult res = flow.result();
     * }</pre>
     */
    @com.jdogo.api.Beta
    public static final class AskFlow {
        private final String question;
        private final Object data;
        private final AskOptions options;
        private String prompt;
        private boolean routing = true;
        private Map<String, Integer> tokens1;
        private String expr;
        private String fallbackReason;
        private AskResult result;

        private AskFlow(String question, Object data, AskOptions options) {
            this.question = question != null ? question.trim() : "";
            this.data = data;
            this.options = options == null ? AskOptions.DEFAULT : options;
            this.prompt = formatRoutingPrompt(this.question, data); // step 1: the schema card and the question
        }

        public static AskFlow start(String question, Object data, AskOptions options) {
            return new AskFlow(question, data, options);
        }

        /** The prompt to send next; null once {@link #done()}. */
        public String prompt() {
            return result == null ? prompt : null;
        }

        public boolean done() {
            return result != null;
        }

        /** The answer; throws until {@link #done()}. */
        public AskResult result() {
            if (result == null) throw new IllegalStateException("ask is not done: send prompt() and pass the reply to reply()");
            return result;
        }

        /** The model's reply to {@link #prompt()}: a String, or a map with the content and token counts. */
        public AskFlow reply(Object response) {
            if (result != null) throw new IllegalStateException("ask is already done");
            var entry = unpackLlmResponse(response);
            if (routing) {
                routing = false;
                route(entry.getKey(), entry.getValue());
            } else {
                // step 2: the model read the rows
                result = new AskResult(entry.getKey(), "rows", expr, mergeTokens(tokens1, entry.getValue()), true,
                        fallbackReason, entry.getKey(), Collections.emptyList(), null, 0);
            }
            return this;
        }

        private void route(String reply1, Map<String, Integer> tokens) {
            tokens1 = tokens;
            if (isNeedRows(reply1)) {
                fallbackReason = "need_rows";
                if (!options.fallbackEnabled()) {
                    result = new AskResult(null, "rows", null, tokens1, false, "need_rows", reply1, Collections.emptyList(), null, 0);
                    return;
                }
                prompt = formatQueryPrompt(question, data);
                return;
            }
            expr = parseComputeAnswer(reply1);
            if (expr != null) {
                if (!options.allowGroupBy() && isGroupByQuery(expr)) {
                    fallbackReason = "group_by_disabled";
                } else {
                    com.jdogo.ai.compute.JDogoCompute.ComputeResult compRes = com.jdogo.ai.compute.JDogoCompute.runCompute(expr, data, true);
                    if (compRes.ok()) {
                        String check = verifyComputeResult(expr, data, compRes.value());
                        result = new AskResult(compRes.value(), "compute", expr, tokens1, false, null, reply1,
                                compRes.rowRefs(), check, compRes.matchedRows());
                        return;
                    }
                    fallbackReason = "execution_error";
                }
            } else {
                fallbackReason = "unparseable";
            }
            if (!options.fallbackEnabled()) {
                result = new AskResult(null, "compute", expr, tokens1, false, fallbackReason, reply1, Collections.emptyList(), null, 0);
                return;
            }
            prompt = formatQueryPrompt(question, data); // step 2: send the rows
        }
    }
}
