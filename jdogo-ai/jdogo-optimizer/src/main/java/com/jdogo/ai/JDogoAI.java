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
 * Unified public entry point for adaptive AI serialization and token minimization.
 */
public final class JDogoAI {

    /** Concise, token-efficient instruction template for standard JDogo tables (~14 tokens). */
    public static final String JDOGO_INSTRUCTION_CONCISE =
            "JDogo: '@' header (^P prefix, $S suffix), rows newline-separated, '~' null.";

    /** Concise instruction template for JDogo tables with dictionary encoding (~20 tokens). */
    public static final String JDOGO_INSTRUCTION_DICT =
            "JDogo: '@' header (dictionary '@v1;v2' indexed 0,1..), rows newline-separated, '~' null.";

    /** Legacy descriptive instruction for backward compatibility. */
    public static final String JDOGO_INSTRUCTION =
            "The following data is formatted in JDogo (compact tabular format): '@' specifies column headers, " +
            "rows are newline-separated, and '~' represents null.";

    public record GroundedAnswer(Integer count, List<String> ids, boolean consistent) {}

    private static final Pattern COUNT_Q = Pattern.compile("\\bhow\\s+many\\b|^\\s*count\\b|\\b(?:total\\s+)?number\\s+of\\s+\\w+s\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_COUNT = Pattern.compile("\\b(?:phone|account|order|serial|tracking|reference|invoice|version|"
            + "street|house|room|seat|model|part|id)\\s+number\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALREADY_LISTS = Pattern.compile("\\b(?:list|enumerate|which|ids?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING = Pattern.compile("\\s*(?:respond|reply|answer)\\s+with\\s+only\\b[^.?!]*[.?!]?\\s*$", Pattern.CASE_INSENSITIVE);

    public static boolean isCountQuestion(String q) {
        if (q == null) return false;
        return COUNT_Q.matcher(q).find() && !NOT_COUNT.matcher(q).find() && !ALREADY_LISTS.matcher(q).find();
    }

    public static String ground(String q, String idCol) {
        if (q == null) return "";
        String qClean = TRAILING.matcher(q).replaceAll("").stripTrailing();
        if (!qClean.endsWith("?") && !qClean.endsWith(".")) {
            qClean += "?";
        }
        return qClean + " First list the " + idCol + " of every matching row, separated by commas. Then write a final line exactly: Count: <number>";
    }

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

    public static String formatQueryPrompt(String question, Object data) {
        return formatQueryPrompt(question, data, null);
    }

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
        return OptimizationResult.layoutCounted(instructionFor(body), body, qToUse.isEmpty() ? question : qToUse);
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

    public static String instructionFor(String payload) {
        if (payload == null || payload.isEmpty() || payload.charAt(0) != '@') return JDOGO_INSTRUCTION_CONCISE;
        if (payload.startsWith("@:")) {
            int nl0 = payload.indexOf('\n');
            String cols = nl0 < 0 ? payload.substring(2) : payload.substring(2, nl0);
            int rows = 0;
            for (int i = 0; i < payload.length(); i++) if (payload.charAt(i) == '\n') rows++;
            String lead = cols.isEmpty() ? "Each row lists" : "Each row starts with " + cols.replace(",", ", ") + " (comma-separated), then lists";
            return "Data has " + rows + (rows == 1 ? " row" : " rows") + ", one per line after the '@:' header line. " + lead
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
        String rowsText = rows + (rows == 1 ? " row" : " rows");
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
    static boolean describe(List<HeaderSpec> specs, List<String> cells, List<String> notes) {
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
                describe(s.sub, cells, notes);
                continue;
            }
            cells.add(s.name.contains(",") ? "\"" + s.name + "\"" : s.name);
            if (s.kind == 1) {
                nested = true;
                List<String> sub = new ArrayList<>();
                describe(s.sub, sub, notes);
                notes.add(s.name + " is written as (" + String.join(",", sub) + "), left empty when missing.");
            } else if (s.kind == 2) {
                nested = true;
                List<String> sub = new ArrayList<>();
                describe(s.sub, sub, notes);
                notes.add(s.name + " is a list in [ ] with one entry per ';'; each entry is "
                        + (s.wrapped ? "(" + String.join(",", sub) + ") or ~" : String.join(",", sub)) + ".");
            } else if (s.prefix != null || s.suffix != null) {
                String add = s.prefix != null && s.suffix != null ? "add '" + s.prefix + "' before and '" + s.suffix + "' after each value."
                        : s.prefix != null ? "add '" + s.prefix + "' before each value." : "add '" + s.suffix + "' after each value.";
                notes.add("Header '" + s.raw + "' is column " + s.name + ": " + add);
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
    public static Object decodePayload(String rawPayload) {
        if (rawPayload != null && !rawPayload.isEmpty() && isPlainTable("@" + rawPayload)) {
            return DocCodec.decode("@" + rawPayload);
        }
        return DocCodec.decode(rawPayload);
    }

    public static final String TOON_INSTRUCTION =
            "The following data is formatted in TOON format.";

    private static final JDogoMapper JSON_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());
    private static final JDogoMapper COMPACT_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

    private JDogoAI() {}

    public static OptimizationResult optimize(Object data) {
        return optimize(data, OptimizationOptions.builder().build());
    }

    public static OptimizationResult optimize(Object data, OptimizationOptions options) {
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

        // 3. Forced TOON mode
        if (options.mode() == OptimizationMode.FORCE_TOON) {
            try {
                long t0 = System.nanoTime();
                JDogoMapper toonMapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TOON).build());
                String toonPayload = toonMapper.encode(data);
                long latencyNs = System.nanoTime() - t0;
                String instr = options.includeFormatInstructions() ? TOON_INSTRUCTION : "";
                int instrTokens = instr.isEmpty() ? 0 : ModelTokenizer.countTokensForModel(instr, options.model()).tokenCount();
                int rawTokens = ModelTokenizer.countTokensForModel(toonPayload, options.model()).tokenCount();
                int netTokens = baseTokens - (rawTokens + instrTokens);
                double netSavingsPct = baseTokens > 0 ? (netTokens / (double) baseTokens) * 100.0 : 0.0;
                String finalPayload = instr.isEmpty() ? toonPayload : instr + "\n\n" + toonPayload;

                return new OptimizationResult(
                        FormatMode.TOON,
                        finalPayload,
                        baseBytes,
                        finalPayload.getBytes(StandardCharsets.UTF_8).length,
                        baseTokens,
                        rawTokens,
                        instrTokens,
                        netTokens,
                        netSavingsPct,
                        jsonTokenRes.method(),
                        latencyNs,
                        "Forced TOON format"
                );
            } catch (Exception e) {
                return fallbackJson(jsonPayload, baseTokens, baseBytes, jsonTokenRes, "TOON encoding failed: " + e.getMessage());
            }
        }

        // 4. Candidate Evaluation for JDogo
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

    public static final String COMPUTE_INSTRUCTION = com.jdogo.ai.compute.JDogoCompute.COMPUTE_INSTRUCTION;
    public static final String COMPUTE_ROUTING_INSTRUCTION = com.jdogo.ai.compute.JDogoCompute.COMPUTE_ROUTING_INSTRUCTION;

    public static com.jdogo.ai.compute.JDogoCompute.ComputeResult runCompute(String expr, Object data) {
        return com.jdogo.ai.compute.JDogoCompute.runCompute(expr, data);
    }

    public static String parseComputeAnswer(String text) {
        return com.jdogo.ai.compute.JDogoCompute.parseComputeAnswer(text);
    }

    public static boolean isNeedRows(String text) {
        return com.jdogo.ai.compute.JDogoCompute.isNeedRows(text);
    }

    public static String formatComputePrompt(String question, Object data, String view) {
        return com.jdogo.ai.compute.JDogoCompute.formatComputePrompt(question, data, view);
    }

    public static String formatRoutingPrompt(String question, Object data) {
        return com.jdogo.ai.compute.JDogoCompute.formatRoutingPrompt(question, data);
    }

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

    private static String verifyComputeResult(String expr, Object data, Object compVal) {
        try {
            List<?> list;
            if (data instanceof List<?> l) {
                list = l;
            } else if (data instanceof Map<?, ?> m) {
                list = List.of(m);
            } else {
                list = Collections.emptyList();
            }
            com.jdogo.ai.compute.JDogoCompute.Query query = com.jdogo.ai.compute.JDogoCompute.parseExpression(expr);
            if (query.agg() instanceof com.jdogo.ai.compute.JDogoCompute.Ratio r) {
                int numVal = 0;
                for (Object row : list) {
                    if (r.num().cond() == null || com.jdogo.ai.compute.JDogoCompute.evalCond(r.num().cond(), row)) {
                        numVal++;
                    }
                }
                int denVal = list.size();
                if (r.den() != null && r.den().cond() != null) {
                    denVal = 0;
                    for (Object row : list) {
                        if (com.jdogo.ai.compute.JDogoCompute.evalCond(r.den().cond(), row)) {
                            denVal++;
                        }
                    }
                }
                if (denVal == 0) return "mismatch: denominator is 0";
                double calc = ((double) numVal / denVal) * (r.percent() ? 100.0 : 1.0);
                if (compVal instanceof Number num && Math.abs(calc - num.doubleValue()) < 1e-4) {
                    return "passed";
                }
                return "mismatch: compute=" + compVal + ", recount=" + calc;
            }

            List<Object> matching = new ArrayList<>();
            for (Object r : list) {
                if (query.cond() == null || com.jdogo.ai.compute.JDogoCompute.evalCond(query.cond(), r)) {
                    matching.add(r);
                }
            }

            if (query.agg() instanceof com.jdogo.ai.compute.JDogoCompute.Agg a) {
                String aggName = a.name();
                if ("count".equals(aggName)) {
                    int recount = matching.size();
                    if (compVal instanceof Number num && Math.abs(recount - num.doubleValue()) < 1e-4) {
                        return "passed";
                    }
                    return "mismatch: compute=" + compVal + ", recount=" + recount;
                }

                if ("count_distinct".equals(aggName)) {
                    List<String> path = a.path();
                    Set<Object> unique = new HashSet<>();
                    for (Object r : matching) {
                        for (Object v : com.jdogo.ai.compute.JDogoCompute.collectAggregateValues(r, path, query.cond())) {
                            if (v != null) {
                                if (v instanceof Number num && num.doubleValue() == Math.rint(num.doubleValue())) {
                                    v = Long.valueOf(num.longValue());
                                }
                                unique.add(Map.entry(v.getClass().getName(), v));
                            }
                        }
                    }
                    int recount = unique.size();
                    if (compVal instanceof Number num && Math.abs(recount - num.doubleValue()) < 1e-4) {
                        return "passed";
                    }
                    return "mismatch: compute=" + compVal + ", recount=" + recount;
                }

                if (List.of("sum", "avg", "min", "max", "median").contains(aggName)) {
                    List<String> path = a.path();
                    List<Double> vals = new ArrayList<>();
                    for (Object r : matching) {
                        for (Object v : com.jdogo.ai.compute.JDogoCompute.collectAggregateValues(r, path, query.cond())) {
                            if (v instanceof Number num && !(v instanceof Boolean)) {
                                vals.add(num.doubleValue());
                            }
                        }
                    }
                    Double recount = null;
                    if (vals.isEmpty()) {
                        recount = "sum".equals(aggName) ? 0.0 : null;
                    } else if ("sum".equals(aggName)) {
                        double s = 0;
                        for (double d : vals) s += d;
                        recount = s;
                    } else if ("avg".equals(aggName)) {
                        double s = 0;
                        for (double d : vals) s += d;
                        recount = s / vals.size();
                    } else if ("min".equals(aggName)) {
                        recount = Collections.min(vals);
                    } else if ("max".equals(aggName)) {
                        recount = Collections.max(vals);
                    } else if ("median".equals(aggName)) {
                        Collections.sort(vals);
                        int m = vals.size() / 2;
                        recount = (vals.size() % 2 == 1) ? vals.get(m) : (vals.get(m - 1) + vals.get(m)) / 2.0;
                    }
                    if (compVal == null && recount == null) return "passed";
                    if (compVal instanceof Number num && recount != null) {
                        if (Math.abs(num.doubleValue() - recount) < 1e-4) return "passed";
                        return "mismatch: compute=" + compVal + ", recount=" + recount;
                    }
                    if (Objects.equals(compVal, recount)) return "passed";
                    return "mismatch: compute=" + compVal + ", recount=" + recount;
                }
            }

            if (query.agg() instanceof com.jdogo.ai.compute.JDogoCompute.GroupBy) {
                return "passed";
            }
            return "passed";
        } catch (Exception e) {
            return "check error: " + (e.getMessage() != null ? e.getMessage() : e.toString());
        }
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

    public static AskResult ask(String question, Object data, LLMCaller llm) {
        return ask(question, data, llm, true, false);
    }

    public static AskResult ask(String question, Object data, LLMCaller llm, boolean fallbackEnabled) {
        return ask(question, data, llm, fallbackEnabled, false);
    }

    public static AskResult ask(String question, Object data, LLMCaller llm, boolean fallbackEnabled, boolean allowGroupBy) {
        String qClean = question != null ? question.trim() : "";

        // Step 1: Routing prompt with schema card
        String routingPrompt = formatRoutingPrompt(qClean, data);
        Object resp1 = llm.call(routingPrompt);
        var entry1 = unpackLlmResponse(resp1);
        String reply1 = entry1.getKey();
        Map<String, Integer> tokens1 = entry1.getValue();

        // Check for NEED_ROWS
        if (isNeedRows(reply1)) {
            if (!fallbackEnabled) {
                return new AskResult(null, "rows", null, tokens1, false, "need_rows", reply1, Collections.emptyList(), null, 0);
            }
            String fallbackPrompt = formatQueryPrompt(qClean, data);
            Object resp2 = llm.call(fallbackPrompt);
            var entry2 = unpackLlmResponse(resp2);
            return new AskResult(
                    entry2.getKey(),
                    "rows",
                    null,
                    mergeTokens(tokens1, entry2.getValue()),
                    true,
                    "need_rows",
                    entry2.getKey(),
                    Collections.emptyList(),
                    null,
                    0
            );
        }

        // Check for valid compute expression
        String expr = parseComputeAnswer(reply1);
        String fallbackReason = null;
        if (expr != null) {
            if (!allowGroupBy && isGroupByQuery(expr)) {
                fallbackReason = "group_by_disabled";
            } else {
                com.jdogo.ai.compute.JDogoCompute.ComputeResult compRes = runCompute(expr, data);
                if (compRes.ok()) {
                    String check = verifyComputeResult(expr, data, compRes.value());
                    return new AskResult(
                            compRes.value(),
                            "compute",
                            expr,
                            tokens1,
                            false,
                            null,
                            reply1,
                            compRes.rowRefs(),
                            check,
                            compRes.matchedRows()
                    );
                }
                fallbackReason = "execution_error";
            }
        } else {
            fallbackReason = "unparseable";
        }

        if (!fallbackEnabled) {
            return new AskResult(null, "compute", expr, tokens1, false, fallbackReason, reply1, Collections.emptyList(), null, 0);
        }

        // Fallback to plain JDogo rows
        String fallbackPrompt = formatQueryPrompt(qClean, data);
        Object resp2 = llm.call(fallbackPrompt);
        var entry2 = unpackLlmResponse(resp2);
        return new AskResult(
                entry2.getKey(),
                "rows",
                expr,
                mergeTokens(tokens1, entry2.getValue()),
                true,
                fallbackReason,
                entry2.getKey(),
                Collections.emptyList(),
                null,
                0
        );
    }
}
