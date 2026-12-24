package com.jdogo.core.doc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import com.jdogo.core.reflect.ClassDescriptor;
import com.jdogo.core.reflect.ClassIntrospector;
import com.jdogo.core.reflect.PropertyDescriptor;

/**
 * JDogo document codec: a lossless, order-preserving encoding of generic JSON-like trees
 * (Map / List / String / Number / Boolean / null).
 *
 * <p>Layout. The first line of a structured document is a header that carries the whole
 * structure; the following lines carry only data, one row per line, cells separated by {@code ,} (array elements by {@code ;}).
 *
 * <pre>
 *   @id,name,addr{city,zip},tags,conds[]{code,onset}    list of rows
 *   @=a,b,c{d,e}                                         single object
 *   @{}plan,seats                                        object of records, key is the first cell
 *   @[]                                                  list of scalar lists, one per line
 * </pre>
 *
 * <p>Header field suffixes: {@code {..}} nested object, {@code ?{..}} nullable or optional object,
 * {@code []{..}} array of objects, {@code []?{..}} same with null elements, {@code =V} constant column,
 * {@code @a;b;c} dictionary column, {@code ^PFX} common prefix, {@code +} delta column.
 *
 * <p>An empty cell means "key absent", {@code ~} means null, so sparse rows round-trip exactly.
 * Strings that could be misread as another type are quoted, numbers keep their exact text.
 * Anything that is not table shaped falls back to a compact inline form ({@code [a,b]}, {@code {k:v}}).
 */
public final class DocCodec {

    private DocCodec() {}

    public static final class Config {
        private final int maxDepth;
        private final int maxCollection;
        private final boolean rleRepeat;
        private final boolean deltaCompression;
        private final Map<Class<?>, DocTypeAdapter<?>> adapters;

        public Config(int maxDepth, int maxCollection, boolean rleRepeat, boolean deltaCompression, Map<Class<?>, DocTypeAdapter<?>> adapters) {
            this.maxDepth = maxDepth;
            this.maxCollection = maxCollection;
            this.rleRepeat = rleRepeat;
            this.deltaCompression = deltaCompression;
            this.adapters = adapters != null ? Map.copyOf(adapters) : Map.of();
        }

        public int maxDepth() { return maxDepth; }
        public int maxCollection() { return maxCollection; }
        public boolean rleRepeat() { return rleRepeat; }
        public boolean deltaCompression() { return deltaCompression; }
        public Map<Class<?>, DocTypeAdapter<?>> adapters() { return adapters; }
    }

    public static final class Builder {
        // The same defaults as DocCodec.decode(String) and the Python and TypeScript SDKs (spec/SPEC_2.0.md).
        private int maxDepth = com.jdogo.api.JDogoConfig.DEFAULT_MAX_DEPTH;
        private int maxCollection = com.jdogo.api.JDogoConfig.DEFAULT_MAX_COLLECTION_SIZE;
        private boolean rleRepeat = true;
        private boolean deltaCompression = true;
        private final Map<Class<?>, DocTypeAdapter<?>> adapters = new HashMap<>();

        public Builder maxDepth(int maxDepth) { this.maxDepth = maxDepth; return this; }
        public Builder maxCollection(int maxCollection) { this.maxCollection = maxCollection; return this; }
        public Builder rleRepeat(boolean rleRepeat) { this.rleRepeat = rleRepeat; return this; }
        public Builder deltaCompression(boolean deltaCompression) { this.deltaCompression = deltaCompression; return this; }

        public Builder registerAdapter(DocTypeAdapter<?> adapter) {
            this.adapters.put(adapter.targetType(), adapter);
            return this;
        }

        public Engine build() {
            return new Engine(new Config(maxDepth, maxCollection, rleRepeat, deltaCompression, adapters));
        }
    }

    public static final class Engine {
        private final Config config;

        public Engine(Config config) {
            this.config = config;
        }

        public Config config() { return config; }

        public String encode(Object v) {
            checkDepth(v, config.maxDepth());   // the engine's own limit, which may be above the default
            return encodeUnchecked(v, config.rleRepeat());
        }

        public Object decode(String text) {
            return DocCodec.decode(text, config.maxDepth(), config.maxCollection());
        }

        public <T> String encodeRecords(List<T> records) {
            checkDepth(records, config.maxDepth());
            return DocCodec.encodeRecords(records);
        }

        public <T> List<T> decodeRecords(String text, Class<T> targetClass) {
            return DocCodec.decodeRecords(text, targetClass);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    private static final Object ABSENT = new Object();

    // ------------------------------------------------------------------ support check

    public static boolean supports(Object v) {
        return supports(v, 0);
    }

    private static boolean supports(Object v, int depth) {
        if (depth > 2000) return false;
        if (v == null || v instanceof String || v instanceof Boolean) return true;
        if (v instanceof Number) {
            return v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte
                    || v instanceof BigInteger || v instanceof BigDecimal || v instanceof Double || v instanceof Float;
        }
        if (v instanceof double[] || v instanceof int[] || v instanceof long[] || v instanceof float[]
                || v instanceof boolean[] || v instanceof byte[] || v instanceof short[] || v instanceof Object[]) {
            return true;
        }
        if (v instanceof Collection<?> c) {
            for (Object o : c) if (!supports(o, depth + 1)) return false;
            return true;
        }
        if (v instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String)) return false;
                if (!supports(e.getValue(), depth + 1)) return false;
            }
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ field model

    private static final int ANY = 0, OBJ = 1, ARR = 2, CONST = 3, DICT = 4, PREFIX = 5, DELTA = 6;
    /** Spec 2.2: {@code +t} / {@code +t3}, UTC timestamps stored as differences (see {@link DocTime}). */
    private static final int TIME = 7;

    static final class Field {
        final String name;
        int kind = ANY;
        List<Field> sub;
        boolean wrapped;
        Object constVal;
        List<String> dict;
        Map<String, Integer> dictIndex;
        String prefix;
        String suffix;
        boolean delta;
        /** TIME columns: {@link DocTime#SECONDS} ({@code +t}) or {@link DocTime#MILLIS} ({@code +t3}). */
        int timeUnit;
        /** TIME columns, while decoding: reuses the date text of the previous cell. */
        DocTime.ColumnFormatter timeFormatter;
        long prev;
        Object prevVal;
        /** Copy sizes (spec 2.3.2 rule 8.1): the text as written of the constant, each dictionary entry, the prefix
         * plus suffix, and the cell that a '^' repeats. */
        int constSize;
        List<Integer> dictSizes;
        int affixSize;
        int prevSize;
        boolean rleRepeat = true;
        /** Key-preserving mode: write integral doubles (5.0) as plain integers (5). */
        boolean trimIntegral;

        Field(String name) {
            this.name = name;
        }
    }

    private static final class Opts {
        final boolean nest;
        final boolean opt;
        final boolean rleRepeat;
        final boolean allowDict;
        final boolean allowDelta;
        final boolean allowAffine;
        final boolean preserveKeys;
        /** Question text the payload will be asked with (key-preserving mode only); may be null. */
        String question;
        boolean sawNested;
        /** Spec 2.2 time columns ({@code +t}); off unless {@link EncodeOptions#timeDeltas()} asks for them. */
        boolean timeDeltas;

        Opts(boolean nest, boolean opt) {
            this(nest, opt, true, true, true, true, false);
        }

        Opts(boolean nest, boolean opt, boolean rleRepeat) {
            this(nest, opt, rleRepeat, opt, opt, opt, false);
        }

        Opts(boolean nest, boolean opt, boolean rleRepeat, boolean allowDict, boolean allowDelta, boolean allowAffine) {
            this(nest, opt, rleRepeat, allowDict, allowDelta, allowAffine, false);
        }

        Opts(boolean nest, boolean opt, boolean rleRepeat, boolean allowDict, boolean allowDelta, boolean allowAffine, boolean preserveKeys) {
            this.nest = nest;
            this.opt = opt;
            this.rleRepeat = rleRepeat;
            this.allowDict = allowDict;
            this.allowDelta = allowDelta;
            this.allowAffine = allowAffine;
            this.preserveKeys = preserveKeys;
        }

        boolean nest() { return nest; }

        boolean opt() { return opt; }
    }

    // ------------------------------------------------------------------ depth check

    /**
     * Refuse values nested deeper than every JDogo decoder reads (default 64),
     * so encode never writes text that decode (or Python, or TypeScript) would reject.
     */
    public static void checkDepth(Object obj) {
        checkDepth(obj, com.jdogo.api.JDogoConfig.DEFAULT_MAX_DEPTH);
    }

    public static void checkDepth(Object obj, int maxDepth) {
        if (obj == null) return;
        checkDepthRecursive(obj, 1, maxDepth);
    }

    /**
     * Whether a value can hold other values. Scalars are tested first as classes (String and Boolean are
     * final, Number is a class): a failing instanceof against an interface such as Map or Collection makes
     * HotSpot scan the class's interface list, and doing that for every cell of a large table cost as much
     * as encoding it.
     */
    private static boolean isContainer(Object v) {
        if (v == null || v instanceof String || v instanceof Number || v instanceof Boolean) return false;
        return v instanceof Map<?, ?> || v instanceof Collection<?> || v instanceof Object[];
    }

    private static void checkDepthRecursive(Object v, int d, int maxDepth) {
        if (d > maxDepth) {
            throw new DocLimitException("Maximum recursion depth exceeded: " + d + " > " + maxDepth);
        }
        // Only containers are followed; primitive arrays hold no containers.
        if (v instanceof Map<?, ?> map) {
            for (Object child : map.values()) {
                if (isContainer(child)) checkDepthRecursive(child, d + 1, maxDepth);
            }
        } else if (v instanceof List<?> list && v instanceof java.util.RandomAccess) {
            for (int i = 0, n = list.size(); i < n; i++) {
                Object child = list.get(i);
                if (isContainer(child)) checkDepthRecursive(child, d + 1, maxDepth);
            }
        } else if (v instanceof Collection<?> coll) {
            for (Object child : coll) {
                if (isContainer(child)) checkDepthRecursive(child, d + 1, maxDepth);
            }
        } else if (v instanceof Object[] arr) {
            for (Object child : arr) {
                if (isContainer(child)) checkDepthRecursive(child, d + 1, maxDepth);
            }
        }
    }

    // ------------------------------------------------------------------ encode

    // Each public entry point checks the depth once, then calls an unchecked path: the check walks the whole
    // value, so repeating it on every internal hop costs a measurable share of encode time on large tables.

    public static String encode(Object v) {
        checkDepth(v);
        return encodeUnchecked(v, true);
    }

    public static String encode(Object v, boolean rleRepeat) {
        checkDepth(v);
        return encodeUnchecked(v, rleRepeat);
    }

    /**
     * Options for {@link #encode(Object, EncodeOptions)}.
     *
     * @param timeDeltas spec 2.2: write columns of canonical UTC timestamps ({@code 2026-11-01T08:05:51Z}, or with
     *                   exactly three fraction digits) as {@code +t} / {@code +t3} differences. Readers that only
     *                   know spec 2.1 reject such documents, so turn it on once every reader is on 2.2.
     */
    public record EncodeOptions(boolean timeDeltas) {
        /** The defaults: the same output as {@link #encode(Object)}. */
        public static final EncodeOptions DEFAULT = new EncodeOptions(false);
    }

    /** The compact document with the given options; {@link EncodeOptions#DEFAULT} gives {@link #encode(Object)}. */
    public static String encode(Object v, EncodeOptions options) {
        if (options == null || !options.timeDeltas()) return encode(v);
        checkDepth(v);
        // The same path as encode(Object): no call uses the memoized-schema shortcut any more (see encodeUnchecked).
        Opts first = new Opts(true, true, true);
        first.timeDeltas = true;
        String best = encodeWith(v, first);
        if (best != null && first.sawNested) {
            Opts flatOpts = new Opts(false, true, true);
            flatOpts.timeDeltas = true;
            String flat = encodeWith(v, flatOpts);
            if (flat != null && flat.length() < best.length()) best = flat;
        }
        if (best == null || best.length() < 256) {
            String inline = encodeInlineTop(v);
            if (best == null || inline.length() <= best.length()) best = inline;
        }
        return best;
    }

    private static String encodeUnchecked(Object v, boolean rleRepeat) {
        if (!rleRepeat) {
            return encodeOptimizedUnchecked(v, false);
        }
        // No memoized-schema shortcut here: a schema cached by column names made the output depend on earlier
        // calls (a plain column cached for one table was reused for another that needs a prefix), and a compiled
        // schema skips the inline comparison. Every call now decides from its own data, as in Python and TypeScript.
        return encodeOptimizedUnchecked(v, true);
    }

    /**
     * Standard baseline JDogo encoding: schema-hoisted tabular representation
     * WITHOUT value-level transforms (no dictionary, no deltas, no prefix hoisting, no ditto marks).
     */
    public static String encodeStandard(Object v) {
        checkDepth(v);
        return withJavaDoubles(() -> {
            String res = encodeWith(v, new Opts(false, false, false, false, false, false));
            if (res != null) return res;
            return encodeInlineTop(v);
        });
    }

    /**
     * Inline doubles are written as {@link Double#toString(double)} ({@code 0.5}, {@code 1.0E7}) while this is
     * set, and with the leading zero dropped ({@code .5}, spec rule 5.6) otherwise. The standard and legible
     * encoders set it: their output is byte-for-byte the Python and TypeScript readable encoders', which spell
     * doubles like Java's Double.toString. The compact encoder leaves it unset.
     */
    private static final ThreadLocal<boolean[]> JAVA_DOUBLES = ThreadLocal.withInitial(() -> new boolean[1]);

    private static String withJavaDoubles(java.util.function.Supplier<String> encode) {
        boolean[] flag = JAVA_DOUBLES.get();
        boolean outer = flag[0];
        flag[0] = true;
        try {
            return encode.get();
        } finally {
            flag[0] = outer;
        }
    }

    private static void appendInlineDouble(StringBuilder sb, double d) {
        if (JAVA_DOUBLES.get()[0]) {
            // NaN and Infinity are not JSON numbers: written as null, as JSON.stringify and pandas do
            if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
            else sb.append(d);
        } else {
            DocEscaper.appendDouble(sb, d);
        }
    }

    /**
     * Legible enterprise JDogo encoding: schema-hoisted tabular representation with
     * boundary-snapped prefix and suffix hoisting and constant column hoisting,
     * but strictly WITHOUT dictionary indirection, deltas, or ditto marks.
     */
    public static String encodeLegible(Object v) {
        checkDepth(v);
        return withJavaDoubles(() -> {
            String res = encodeWith(v, new Opts(false, true, false, false, false, true));
            if (res != null) return res;
            return encodeInlineTop(v);
        });
    }

    /**
     * Key-preserving Legible enterprise JDogo encoding: behaves like encodeLegible,
     * but never strips prefixes or suffixes from identifier columns.
     */
    public static String encodeLegibleKeys(Object v) {
        return encodeLegibleKeys(v, null);
    }

    /**
     * Key-preserving Legible encoding for a known question: any column whose values the question
     * quotes (e.g. "where email is henry.smith@acme.io") is written verbatim, so the model can match
     * the question text against the data without reconstructing hoisted prefixes or suffixes.
     */
    public static String encodeLegibleKeys(Object v, String question) {
        return encodeLegibleKeys(v, question, false);
    }

    /**
     * Key-preserving Legible encoding that keeps wide, sparse lists of objects as one CSV table
     * (empty cell = field absent, value prefixes and suffixes hoisted) instead of the "@:" hybrid rows,
     * whenever a table form exists. On sparse data this is often far smaller than the hybrid form
     * (sparse_events: 2,093 vs 2,429 o200k tokens), but live runs rejected it: DeepSeek V4.1 Flash scored
     * 15/26 against 25/26 for the hybrid rows (11 truncations, p = 0.002), Mistral Large 4 73% against
     * 100%. Kept only for experiments; do not ship it.
     */
    public static String encodeLegibleKeysDense(Object v, String question) {
        return encodeLegibleKeys(v, question, true);
    }

    /**
     * Readable JDogo with every value written in full: like encodeLegibleKeys, but no column has a prefix or
     * suffix taken out (a header such as to^svc- with rows reading "search"). Live agent runs showed models
     * dropping such prefixes even when the instruction explains them; the MCP proxy writes this form (spec 2.4
     * rule 3.3). Keys once per table and constant columns stay.
     */
    public static String encodeLegibleVerbatim(Object v) {
        checkDepth(v);
        return withJavaDoubles(() -> encodeLegibleKeysBody(v, null, false, false));
    }

    private static String encodeLegibleKeys(Object v, String question, boolean denseSparse) {
        checkDepth(v);
        return withJavaDoubles(() -> encodeLegibleKeysBody(v, question, denseSparse, true));
    }

    private static String encodeLegibleKeysBody(Object v, String question, boolean denseSparse, boolean affixes) {
        // Try nested headers (col{a,b}, col[]{a,b}) first: for rows that contain objects or lists of
        // objects they remove the repeated inner key names. Keep them only when they are shorter.
        Opts nested = new Opts(true, true, false, false, false, affixes, true);
        nested.question = question;
        String res = encodeWith(v, nested);
        if (res == null || nested.sawNested) {
            Opts flatOpts = new Opts(false, true, false, false, false, affixes, true);
            flatOpts.question = question;
            String flat = encodeWith(v, flatOpts);
            if (flat != null && (res == null || flat.length() <= res.length())) res = flat;
        }
        if (v instanceof List<?> rows && allMaps(rows) && (res == null || (!denseSparse && res.charAt(0) == '@' && isWideSparse(rows)))) {
            // A list of objects that has no table form (conflicting key order) or is wide and sparse:
            // in CSV such rows are runs of empty cells and models must count commas to find a column
            // (live runs: long reasoning, truncations). Keep the leading columns every row has as CSV
            // and label only the remaining fields, which each row lists only when present.
            String hybrid = encodeHybrid(rows);
            if (hybrid != null) return hybrid;
        }
        if (!denseSparse && res != null && res.charAt(0) == '@' && !res.startsWith("@:") && v instanceof List<?> rows
                && hasMissingColumn(rows)) {
            // A column missing from many rows is read by counting empty cells, which models get wrong:
            // name the optional fields instead, unless that makes the payload much longer.
            String hybrid = encodeHybrid(rows);
            if (hybrid != null && hybrid.length() <= PROMPT_HYBRID_MAX_GROWTH * res.length()) return hybrid;
        }
        if (res != null) return res;
        return encodeInlineTop(v);
    }

    /** Minimum column count and maximum fill ratio for a table to be written in the hybrid form. */
    static final int SPARSE_MIN_COLUMNS = 8;
    static final double SPARSE_MAX_FILL = 0.5;
    /** A prompt table also uses hybrid rows when a column is missing from this share of the rows. */
    static final double PROMPT_MISSING_SHARE = 0.2;
    static final double PROMPT_HYBRID_MAX_GROWTH = 1.5;
    private static final java.util.regex.Pattern ISO_DATE_TIME = java.util.regex.Pattern.compile(
            "^\\d{4}-\\d{2}-\\d{2}(T\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?(Z|[+-]\\d{2}:\\d{2})?)?$");

    /** True for 5+ objects where some field is missing from at least PROMPT_MISSING_SHARE of the rows. */
    static boolean hasMissingColumn(List<?> rows) {
        if (rows.size() < 5) return false;
        Map<Object, Integer> counts = new HashMap<>();
        for (Object r : rows) {
            if (!(r instanceof Map<?, ?> m)) return false;
            for (Object k : m.keySet()) counts.merge(k, 1, Integer::sum);
        }
        if (counts.size() < 3) return false;
        for (int c : counts.values()) if (rows.size() - c >= PROMPT_MISSING_SHARE * rows.size()) return true;
        return false;
    }

    private static boolean allDateTimes(List<?> vals) {
        for (Object v : vals) if (!(v instanceof String s) || !ISO_DATE_TIME.matcher(s).matches()) return false;
        return true;
    }

    private static boolean allMaps(List<?> rows) {
        if (rows.size() < 2) return false;
        for (Object r : rows) if (!(r instanceof Map<?, ?>)) return false;
        return true;
    }

    /** True for a list of objects whose union of keys is wide and mostly absent per row. */
    static boolean isWideSparse(List<?> rows) {
        if (rows.size() < 2) return false;
        java.util.Set<Object> keys = new java.util.HashSet<>();
        long present = 0;
        for (Object r : rows) {
            if (!(r instanceof Map<?, ?> m)) return false;
            keys.addAll(m.keySet());
            present += m.size();
        }
        if (keys.size() < SPARSE_MIN_COLUMNS) return false;
        return present < SPARSE_MAX_FILL * keys.size() * rows.size();
    }

    private static final java.util.regex.Pattern HYBRID_NAME = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_.\\-]*");
    private static final java.util.regex.Pattern NUMBER_TOKEN = java.util.regex.Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

    /**
     * Hybrid rows: "@:" + the leading columns every row has (in that order, scalar values), then one row
     * per line: those columns as CSV, then " name=value" for each other field the row has, in row order.
     * Returns null when a key is not a plain name (the caller keeps the table or inline form).
     */
    public static String encodeHybrid(List<?> rows) {
        List<String> dense = null;
        for (Object r : rows) {
            Map<?, ?> m = (Map<?, ?>) r;
            List<String> prefix = new ArrayList<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String k) || !HYBRID_NAME.matcher(k).matches()) return null;
                if (dense != null && prefix.size() >= dense.size()) continue;
                if (dense != null && !dense.get(prefix.size()).equals(k)) break;
                if (!isHybridScalar(e.getValue())) break;
                prefix.add(k);
            }
            if (dense == null) dense = prefix;
            else if (prefix.size() < dense.size()) dense = dense.subList(0, prefix.size());
        }
        // An empty row would be an empty line, which trailing-newline trimming can drop.
        if (dense.isEmpty()) for (Object r : rows) if (((Map<?, ?>) r).isEmpty()) return null;
        // Validate the remaining keys too (rows past the dense prefix).
        for (Object r : rows) for (Object k : ((Map<?, ?>) r).keySet()) {
            if (!(k instanceof String ks) || !HYBRID_NAME.matcher(ks).matches()) return null;
        }
        StringBuilder sb = new StringBuilder("@:");
        for (int i = 0; i < dense.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(dense.get(i));
        }
        for (Object r : rows) {
            sb.append('\n');
            int i = 0;
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) r).entrySet()) {
                if (i < dense.size()) {
                    if (i > 0) sb.append(',');
                    writeHybridScalar(sb, e.getValue());
                    i++;
                    first = false;
                    continue;
                }
                if (!first) sb.append(' ');
                first = false;
                sb.append((String) e.getKey()).append('=');
                Object val = e.getValue();
                if (isHybridScalar(val)) writeHybridScalar(sb, val);
                else writeInline(sb, val, false, false);
            }
        }
        return sb.toString();
    }

    private static boolean isHybridScalar(Object v) {
        return v == null || v instanceof String || v instanceof Number || v instanceof Boolean;
    }

    private static void writeHybridScalar(StringBuilder sb, Object v) {
        if (v == null) { sb.append('~'); return; }
        if (v instanceof Boolean b) { sb.append(b ? "true" : "false"); return; }
        if (v instanceof Number n) {
            // Record lines are readable text: a fraction keeps its leading zero (0.5, -0.25; spec 2.1 rule 5.6),
            // which every record-line reader takes as a number.
            int mark = sb.length();
            DocEscaper.appendNumToken(sb, n);
            if (sb.length() > mark && sb.charAt(mark) == '.') sb.insert(mark, '0');
            else if (sb.length() > mark + 1 && sb.charAt(mark) == '-' && sb.charAt(mark + 1) == '.') sb.insert(mark + 1, '0');
            return;
        }
        String s = (String) v;
        boolean bare = !s.isEmpty() && !s.equals("~") && !s.equals("true") && !s.equals("false")
                && !NUMBER_TOKEN.matcher(s).matches() && s.charAt(0) != '{' && s.charAt(0) != '[';
        for (int i = 0; bare && i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= ' ' || c == ',' || c == '=' || c == '"' || c == '\\') bare = false;
        }
        if (bare) sb.append(s);
        else DocEscaper.quote(sb, s);
    }

    private static Object readHybridScalar(Cursor c, boolean denseCell) {
        if (c.eof()) throw c.err("missing value");
        char ch = c.peek();
        if (ch == '"') return readQuoted(c);
        // A list or object ends at its bracket: the space after it separates the next field, so it is not skipped.
        if (!denseCell && (ch == '{' || ch == '[')) return parseValueRaw(c, false);
        int start = c.p;
        while (!c.eof()) {
            char x = c.peek();
            if (x == ' ' || x == '\n' || (denseCell && x == ',')) break;
            c.p++;
        }
        String tok = c.s.substring(start, c.p);
        if (tok.isEmpty()) throw c.err("empty value");
        if (tok.equals("~")) return null;
        if (tok.equals("true")) return Boolean.TRUE;
        if (tok.equals("false")) return Boolean.FALSE;
        if (NUMBER_TOKEN.matcher(tok).matches()) return parseNumber(tok);
        return tok;
    }

    public static String encodeInline(Object v) {
        checkDepth(v);
        StringBuilder sb = new StringBuilder();
        writeInline(sb, v, false, false);
        return sb.toString();
    }

    /**
     * One value on one line, readable on its own by {@link #decode(String)}: like {@link #encodeInline}, but
     * a string that would start a document (such as {@code @end}) is quoted. Used by the context wire format.
     */
    public static String encodeValue(Object v) {
        checkDepth(v);
        StringBuilder sb = new StringBuilder();
        writeInline(sb, v, false, true);
        return sb.toString();
    }

    public static String encodeOptimized(Object v) {
        return encodeOptimized(v, true);
    }

    public static String encodeOptimized(Object v, boolean rleRepeat) {
        checkDepth(v);
        return encodeOptimizedUnchecked(v, rleRepeat);
    }

    private static String encodeOptimizedUnchecked(Object v, boolean rleRepeat) {
        Opts first = new Opts(true, true, rleRepeat);
        String best = encodeWith(v, first);
        if (best != null && first.sawNested) {
            // nested shapes are usually a win, but a flat table with inline children can be shorter
            String flat = encodeWith(v, new Opts(false, true, rleRepeat));
            if (flat != null && flat.length() < best.length()) best = flat;
        }
        if (best == null || best.length() < 256) {
            String inline = encodeInlineTop(v);
            if (best == null || inline.length() <= best.length()) best = inline;
        }
        return best;
    }

    public static void encode(Object value, java.io.OutputStream out) throws java.io.IOException {
        checkDepth(value);
        ByteDocCodec.encode(value, out);
    }

    public static byte[] encodeToBytes(Object value) {
        checkDepth(value);
        return ByteDocCodec.encodeToBytes(value);
    }

    public static Object decode(java.io.InputStream in) throws java.io.IOException {
        return ByteDocCodec.decode(in);
    }

    public static Object decode(byte[] bytes) {
        return ByteDocCodec.decode(bytes);
    }

    /**
     * Serializes a list of Java 17 Records or POJOs directly to JDogo without intermediate Map allocations.
     */
    public static <T> String encodeRecords(List<T> records) {
        if (records == null || records.isEmpty()) return null;
        Class<?> clazz = records.get(0).getClass();
        ClassDescriptor desc = ClassIntrospector.describe(clazz);
        List<PropertyDescriptor> props = desc.getProperties();

        StringBuilder sb = new StringBuilder(Math.max(128, records.size() * (props.size() * 12)));
        sb.append('@');
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) sb.append(',');
            writeKey(sb, props.get(i).name());
        }

        for (T record : records) {
            sb.append('\n');
            boolean started = false;
            for (int i = 0; i < props.size(); i++) {
                if (started) sb.append(',');
                started = true;
                PropertyDescriptor p = props.get(i);
                Object val;
                try {
                    val = p.getter() != null ? p.getter().invoke(record) : null;
                } catch (Throwable t) {
                    val = null;
                }
                writeInline(sb, val, false, false);
            }
        }
        return sb.toString();
    }

    /**
     * Deserializes a JDogo document directly into a list of typed Java 17 Records or POJOs.
     */
    @SuppressWarnings("unchecked")
    public static <T> List<T> decodeRecords(String text, Class<T> recordClass) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        ClassDescriptor desc = ClassIntrospector.describe(recordClass);
        JDogoColumnarBatch batch = JDogoColumnarReader.read(text);
        int rows = batch.rowCount();
        List<T> result = new ArrayList<>(rows);

        List<PropertyDescriptor> props = desc.getProperties();
        int nProps = props.size();
        int[] colIndices = new int[nProps];
        for (int i = 0; i < nProps; i++) {
            String propName = props.get(i).name();
            colIndices[i] = batch.hasColumn(propName) ? batch.columnIndex(propName) : -1;
        }

        if (desc.isRecord()) {
            Object[] args = new Object[nProps];
            for (int r = 0; r < rows; r++) {
                for (int i = 0; i < nProps; i++) {
                    int col = colIndices[i];
                    if (col >= 0 && !batch.isNull(col, r)) {
                        args[i] = coerce(batch.get(col, r), props.get(i).type());
                    } else {
                        args[i] = defaultFor(props.get(i).type());
                    }
                }
                try {
                    result.add((T) desc.newInstance(args));
                } catch (Exception e) {
                    throw new RuntimeException("Failed to construct record " + recordClass.getName() + " at row " + r, e);
                }
            }
        } else {
            for (int r = 0; r < rows; r++) {
                T obj;
                try {
                    obj = (T) desc.newInstance();
                } catch (Exception e) {
                    throw new RuntimeException("Failed to instantiate " + recordClass.getName(), e);
                }
                for (int i = 0; i < nProps; i++) {
                    int col = colIndices[i];
                    if (col >= 0 && !batch.isNull(col, r)) {
                        PropertyDescriptor p = props.get(i);
                        if (p.setter() != null) {
                            try {
                                p.setter().invoke(obj, coerce(batch.get(col, r), p.type()));
                            } catch (Throwable ignored) {}
                        }
                    }
                }
                result.add(obj);
            }
        }
        return result;
    }

    private static Object coerce(Object val, Class<?> target) {
        if (val == null) return defaultFor(target);
        if (target.isInstance(val)) return val;
        if (target == int.class || target == Integer.class) {
            return val instanceof Number n ? n.intValue() : Integer.parseInt(val.toString());
        }
        if (target == long.class || target == Long.class) {
            return val instanceof Number n ? n.longValue() : Long.parseLong(val.toString());
        }
        if (target == double.class || target == Double.class) {
            return val instanceof Number n ? n.doubleValue() : Double.parseDouble(val.toString());
        }
        if (target == float.class || target == Float.class) {
            return val instanceof Number n ? n.floatValue() : Float.parseFloat(val.toString());
        }
        if (target == boolean.class || target == Boolean.class) {
            return val instanceof Boolean b ? b : Boolean.parseBoolean(val.toString());
        }
        if (target == String.class) {
            return val.toString();
        }
        return val;
    }

    private static Object defaultFor(Class<?> type) {
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0;
        if (type == float.class) return 0.0f;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        return null;
    }

    /**
     * Progressive build-up of the final encoding, for explanations and demos:
     * flat table, then nested structure hoisted into the header, then value transforms.
     * Each entry is {key, label, text}; stages that do not shrink the output are skipped.
     */
    public static List<String[]> stages(Object v) {
        List<String[]> out = new ArrayList<>();
        String flat = encodeWith(v, new Opts(false, false, true));
        String nested = encodeWith(v, new Opts(true, false, true));
        String full = encode(v);
        String prev = null;
        String[][] cand = {{"flat", "Header + rows", flat}, {"nested", "+ Child structure in header", nested}, {"values", "+ Value transforms", full}};
        for (String[] c : cand) {
            if (c[2] == null) continue;
            if (prev != null && c[2].length() >= prev.length()) continue;
            out.add(c);
            prev = c[2];
        }
        if (out.isEmpty() || !out.get(out.size() - 1)[2].equals(full)) out.add(new String[]{"values", "Final", full});
        return out;
    }

    public static String writeLeafCell(Field f, Object v) {
        StringBuilder sb = new StringBuilder();
        writeLeaf(sb, f, v, false);
        return sb.toString();
    }

    private static String encodeInlineTop(Object v) {
        StringBuilder sb = new StringBuilder();
        writeInline(sb, v, false, true);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static String encodeWith(Object v, Opts o) {
        if (v instanceof Collection<?> coll) {
            if (coll.isEmpty()) return null;
            boolean allMaps = true, allLists = true;
            for (Object e : coll) {
                if (!(e instanceof Map<?, ?>)) allMaps = false;
                if (!(e instanceof Collection<?>)) allLists = false;
                if (!allMaps && !allLists) break;
            }
            if (allMaps) {
                List<Map<?, ?>> maps;
                if (coll instanceof List<?> l) {
                    maps = (List<Map<?, ?>>) (List<?>) l;
                } else {
                    maps = new ArrayList<>(coll.size());
                    for (Object e : coll) maps.add((Map<?, ?>) e);
                }
                KeyShape shape = unionKeyShape(maps);
                if (shape == null || shape.keys.isEmpty()) return null;
                List<Field> fields = buildFields(maps, o, shape);
                if (fields == null || cellCount(fields) == 0) return null;
                return table("@", fields, maps, null, shape.uniform);
            }
            if (allLists && coll.size() >= 2) return matrix((Collection<Collection<?>>) (Collection<?>) coll);
            return null;
        }
        if (v instanceof Map<?, ?> map) {
            if (map.isEmpty()) return null;
            boolean allMaps = map.size() >= 2;
            if (allMaps) for (Object e : map.values()) if (!(e instanceof Map<?, ?>)) { allMaps = false; break; }
            if (allMaps) {
                List<Map<?, ?>> maps = new ArrayList<>(map.size());
                for (Object e : map.values()) maps.add((Map<?, ?>) e);
                KeyShape shape = unionKeyShape(maps);
                if (shape != null && !shape.keys.isEmpty()) {
                    List<Field> fields = buildFields(maps, o, shape);
                    if (fields != null && cellCount(fields) > 0) {
                        return table("@{}", fields, maps, new ArrayList<>(map.keySet()), shape.uniform);
                    }
                }
            }
            List<Map<?, ?>> one = List.of(map);
            KeyShape shape = unionKeyShape(one);
            if (shape == null || shape.keys.isEmpty()) return null;
            List<Field> fields = buildFields(one, o, shape);
            if (fields == null || cellCount(fields) == 0) return null;
            return table("@=", fields, one, null, shape.uniform);
        }
        return null;
    }

    private static String matrix(Collection<Collection<?>> rows) {
        for (Collection<?> r : rows) {
            if (r.isEmpty()) return null;
            for (Object x : r) if (x instanceof Map<?, ?> || x instanceof Collection<?>) return null;
        }
        StringBuilder sb = new StringBuilder("@[]");
        for (Collection<?> r : rows) {
            sb.append('\n');
            int i = 0;
            for (Object x : r) {
                if (i++ > 0) sb.append(',');
                writeInline(sb, x, false, false);
            }
        }
        return sb.toString();
    }

    private static String table(String lead, List<Field> fields, List<Map<?, ?>> rows, List<Object> keys) {
        return table(lead, fields, rows, keys, false);
    }

    private static String table(String lead, List<Field> fields, List<Map<?, ?>> rows, List<Object> keys, boolean uniform) {
        int estCapacity = Math.max(128, rows.size() * Math.max(32, fields.size() * 12));
        StringBuilder sb = new StringBuilder(estCapacity);
        sb.append(lead);
        writeSpecs(sb, fields);
        resetState(fields);

        boolean isFlat = true;
        for (Field f : fields) {
            if (f.kind == OBJ || f.kind == ARR) { isFlat = false; break; }
        }

        if (isFlat && keys == null && uniform) {
            writeFlatUniformRows(sb, fields, rows);
            return sb.toString();
        }

        for (int r = 0; r < rows.size(); r++) {
            sb.append('\n');
            int lineStart = sb.length();
            boolean started = false;
            if (keys != null) {
                writeRawString(sb, (String) keys.get(r), false, false);
                started = true;
            }
            writeFields(sb, fields, rows.get(r), started, false);
            if (sb.length() == lineStart) return null; // blank row would be ambiguous
        }
        return sb.toString();
    }

    private static void writeFlatUniformRows(StringBuilder sb, List<Field> fields, List<Map<?, ?>> rows) {
        writeFlatUniformRows(sb, fields.toArray(new Field[fields.size()]), rows);
    }

    private static void writeFlatUniformRows(StringBuilder sb, Field[] fArray, List<Map<?, ?>> rows) {
        int nFields = fArray.length;
        int nRows = rows.size();
        if (nRows == 0) return;

        Map<?, ?> first = rows.get(0);
        boolean directValuesOrder = false;
        if (first instanceof LinkedHashMap<?, ?> lhm0 && lhm0.size() == nFields) {
            directValuesOrder = true;
            int idx = 0;
            for (Object k : lhm0.keySet()) {
                if (!fArray[idx++].name.equals(k)) {
                    directValuesOrder = false;
                    break;
                }
            }
        }

        SchemaRowMap.RowSchema orderedSchema = null; // last schema seen to match fArray column for column
        for (int r = 0; r < nRows; r++) {
            sb.append('\n');
            Map<?, ?> m = rows.get(r);
            boolean started = false;

            if (m instanceof SchemaRowMap srm && srm.isFull()
                    && (srm.schema == orderedSchema || sameColumns(srm.schema, fArray))) {
                orderedSchema = srm.schema;
                Object[] vals = srm.values;
                for (int i = 0; i < nFields; i++) {
                    Field f = fArray[i];
                    if (f.kind == CONST) continue;
                    Object v = vals[i];
                    if (started) sb.append(',');
                    started = true;
                    if (f.rleRepeat && f.kind == ANY && f.prevVal != null && (f.prevVal == v || f.prevVal.equals(v)) && isRepeatShorter(v)) {
                        sb.append('^');
                    } else {
                        writeLeaf(sb, f, v, false);
                        if (f.kind == ANY) f.prevVal = v;
                    }
                }
            } else if (directValuesOrder && m instanceof LinkedHashMap<?, ?> lhm && m.size() == nFields) {
                int i = 0;
                for (Object v : lhm.values()) {
                    Field f = fArray[i++];
                    if (f.kind == CONST) continue;
                    if (started) sb.append(',');
                    started = true;
                    if (f.rleRepeat && f.kind == ANY && f.prevVal != null && (f.prevVal == v || f.prevVal.equals(v)) && isRepeatShorter(v)) {
                        sb.append('^');
                    } else {
                        writeLeaf(sb, f, v, false);
                        if (f.kind == ANY) f.prevVal = v;
                    }
                }
            } else {
                for (int i = 0; i < nFields; i++) {
                    Field f = fArray[i];
                    if (f.kind == CONST) continue;
                    Object v = m.get(f.name);
                    if (v == null && !m.containsKey(f.name)) continue;
                    if (started) sb.append(',');
                    started = true;
                    if (f.rleRepeat && f.kind == ANY && f.prevVal != null && (f.prevVal == v || f.prevVal.equals(v)) && isRepeatShorter(v)) {
                        sb.append('^');
                    } else {
                        writeLeaf(sb, f, v, false);
                        if (f.kind == ANY) f.prevVal = v;
                    }
                }
            }
        }
    }

    /** Whether a row schema lists exactly these fields, in this order. */
    private static boolean sameColumns(SchemaRowMap.RowSchema schema, Field[] fields) {
        if (schema.names.length != fields.length) return false;
        for (int i = 0; i < fields.length; i++) {
            if (!fields[i].name.equals(schema.names[i])) return false;
        }
        return true;
    }

    /** Column k (named key) of a row; a full SchemaRowMap with that name at index k is read by index. */
    private static Object cellAt(Map<?, ?> m, int k, String key) {
        if (m instanceof SchemaRowMap srm && srm.isFull() && k < srm.values.length && key.equals(srm.schema.names[k])) {
            return srm.values[k];
        }
        return m.get(key);
    }

    private static void resetState(List<Field> fields) {
        for (Field f : fields) {
            f.prev = 0;
            f.prevVal = null;
            f.prevSize = 0;
            if (f.sub != null) resetState(f.sub);
        }
    }

    // ---- shape inference

    static final class KeyShape {
        final List<String> keys;
        final boolean uniform;
        KeyShape(List<String> keys, boolean uniform) {
            this.keys = keys;
            this.uniform = uniform;
        }
    }

    private static KeyShape unionKeyShape(List<Map<?, ?>> maps) {
        if (maps.isEmpty()) return new KeyShape(Collections.emptyList(), true);
        Map<?, ?> first = maps.get(0);
        int expectedSize = first.size();
        boolean uniform = true;
        for (int i = 1; i < maps.size(); i++) {
            if (maps.get(i).size() != expectedSize) { uniform = false; break; }
        }
        if (uniform) {
            List<String> u = new ArrayList<>(expectedSize);
            for (Object ko : first.keySet()) {
                if (!(ko instanceof String s)) return null;
                u.add(s);
            }
            boolean matches = true;
            if (first instanceof SchemaRowMap srm0 && srm0.isFull()) {
                // Rows decoded from one table share a schema object, but a sparse row has fewer
                // fields: only full rows of the same schema have the same keys in the same order.
                SchemaRowMap.RowSchema s0 = srm0.schema;
                for (int i = 1; i < maps.size(); i++) {
                    Map<?, ?> m = maps.get(i);
                    if (!(m instanceof SchemaRowMap srm) || srm.schema != s0 || !srm.isFull()) {
                        matches = false;
                        break;
                    }
                }
            } else {
                for (int i = 1; i < maps.size(); i++) {
                    Map<?, ?> m = maps.get(i);
                    if (m.size() != expectedSize) { matches = false; break; }
                    int idx = 0;
                    for (Object ko : m.keySet()) {
                        if (idx >= u.size() || !u.get(idx++).equals(ko)) { matches = false; break; }
                    }
                    if (!matches) break;
                }
            }
            if (matches) return new KeyShape(u, true);
        }

        // Merge every row's key order into one column order (topological sort of "a comes before b"
        // constraints, ties broken by first appearance). The old greedy insertion reported false
        // conflicts whenever optional fields appeared in different subsets, which pushed sparse
        // arrays out of table form. A genuine cycle (rows disagree on order) still returns null.
        Map<String, Integer> firstSeen = new LinkedHashMap<>();
        Map<String, Set<String>> succ = new HashMap<>();
        Map<String, Integer> indeg = new HashMap<>();
        for (Map<?, ?> m : maps) {
            String prev = null;
            for (Object ko : m.keySet()) {
                if (!(ko instanceof String k)) return null;
                if (!firstSeen.containsKey(k)) {
                    firstSeen.put(k, firstSeen.size());
                    indeg.put(k, 0);
                }
                if (prev != null && succ.computeIfAbsent(prev, x -> new HashSet<>()).add(k)) {
                    indeg.merge(k, 1, Integer::sum);
                }
                prev = k;
            }
        }
        PriorityQueue<String> ready = new PriorityQueue<>(Comparator.comparingInt(firstSeen::get));
        for (Map.Entry<String, Integer> e : indeg.entrySet()) if (e.getValue() == 0) ready.add(e.getKey());
        List<String> u = new ArrayList<>(firstSeen.size());
        while (!ready.isEmpty()) {
            String k = ready.poll();
            u.add(k);
            for (String nx : succ.getOrDefault(k, Collections.emptySet())) {
                if (indeg.merge(nx, -1, Integer::sum) == 0) ready.add(nx);
            }
        }
        if (u.size() != firstSeen.size()) return null; // key order conflict
        return new KeyShape(u, false);
    }

    private static List<String> unionKeys(List<Map<?, ?>> maps) {
        KeyShape shape = unionKeyShape(maps);
        return shape != null ? shape.keys : null;
    }

    private static List<Field> buildFields(List<Map<?, ?>> maps, Opts o) {
        KeyShape shape = unionKeyShape(maps);
        return shape != null ? buildFields(maps, o, shape) : null;
    }

    private static List<Field> buildFields(List<Map<?, ?>> maps, Opts o, KeyShape shape) {
        List<String> keys = shape.keys;
        if (keys == null || keys.isEmpty()) return null;
        int nKeys = keys.size();
        int nMaps = maps.size();
        // Every row decides the column forms, as in the Python and TypeScript encoders: a form chosen from a
        // sample (the first 64 rows) and dropped when a later row broke it gave different bytes from the other
        // SDKs on long tables (a timestamp prefix that narrows after row 64), and a less compact column.
        int sampleRows = nMaps;
        List<List<Object>> cols = new ArrayList<>(nKeys);
        for (int k = 0; k < nKeys; k++) cols.add(new ArrayList<>(sampleRows));

        if (shape.uniform) {
            for (int r = 0; r < sampleRows; r++) {
                Map<?, ?> m = maps.get(r);
                if (m instanceof SchemaRowMap srm && srm.isFull() && srm.values.length == nKeys) {
                    Object[] rowVals = srm.values;
                    for (int k = 0; k < nKeys; k++) cols.get(k).add(rowVals[k]);
                } else if (m instanceof LinkedHashMap<?, ?>) {
                    int k = 0;
                    for (Object val : m.values()) cols.get(k++).add(val);
                } else {
                    for (int k = 0; k < nKeys; k++) {
                        String key = keys.get(k);
                        Object val = m.get(key);
                        if (val == null && !m.containsKey(key)) val = ABSENT;
                        cols.get(k).add(val);
                    }
                }
            }
        } else {
            for (int r = 0; r < nMaps; r++) {
                Map<?, ?> m = maps.get(r);
                for (int k = 0; k < nKeys; k++) {
                    String key = keys.get(k);
                    Object val = m.get(key);
                    if (val == null && !m.containsKey(key)) val = ABSENT;
                    cols.get(k).add(val);
                }
            }
        }

        List<Field> out = new ArrayList<>(nKeys);
        for (int k = 0; k < nKeys; k++) {
            Field f = buildField(keys.get(k), cols.get(k), o, k == 0);
            if (f == null) f = new Field(keys.get(k));
            f.rleRepeat = o.rleRepeat;
            if (f.kind == CONST && sampleRows < nMaps) {
                Object cVal = f.constVal;
                String kName = keys.get(k);
                for (int r = sampleRows; r < nMaps; r++) {
                    Map<?, ?> m = maps.get(r);
                    Object v = cellAt(m, k, kName);
                    if (!Objects.equals(cVal, v)) {
                        f.kind = ANY;
                        f.constVal = null;
                        break;
                    }
                }
            } else if (f.kind == PREFIX && sampleRows < nMaps) {
                String pfx = f.prefix;
                String sfx = f.suffix;
                String kName = keys.get(k);
                for (int r = sampleRows; r < nMaps; r++) {
                    Map<?, ?> m = maps.get(r);
                    Object v = cellAt(m, k, kName);
                    if (!(v instanceof String s)) {
                        f.kind = ANY;
                        f.prefix = null;
                        f.suffix = null;
                        break;
                    }
                    if (pfx != null && !s.startsWith(pfx)) {
                        f.kind = ANY;
                        f.prefix = null;
                        f.suffix = null;
                        break;
                    }
                    if (sfx != null && !s.endsWith(sfx)) {
                        f.kind = ANY;
                        f.prefix = null;
                        f.suffix = null;
                        break;
                    }
                }
            } else if (f.kind == DELTA && sampleRows < nMaps) {
                // Delta cells are whole numbers. A later null, decimal or non-number would be truncated
                // or crash the writer, so the column falls back to plain values.
                String kName = keys.get(k);
                for (int r = sampleRows; r < nMaps; r++) {
                    Map<?, ?> m = maps.get(r);
                    Object v = cellAt(m, k, kName);
                    if (!isWholeNumber(v)) {
                        f.kind = ANY;
                        break;
                    }
                }
            } else if (f.kind == TIME && sampleRows < nMaps) {
                // The time form was chosen from the first rows; every later value must be a timestamp of the same unit.
                String kName = keys.get(k);
                for (int r = sampleRows; r < nMaps; r++) {
                    Map<?, ?> m = maps.get(r);
                    Object v = cellAt(m, k, kName);
                    if (!(v instanceof String s) || DocTime.value(s, f.timeUnit) == DocTime.NOT_TIME) {
                        f.kind = ANY;
                        break;
                    }
                }
            } else if (f.kind == DICT && sampleRows < nMaps) {
                // The dictionary was built from the first rows only. A string first seen later is
                // added (while the dictionary stays small); anything else falls back to plain values.
                // Without this, an unseen value was written as "null": silent data loss.
                String kName = keys.get(k);
                int limit = Math.max(16, f.dict.size() * 2);
                for (int r = sampleRows; r < nMaps; r++) {
                    Map<?, ?> m = maps.get(r);
                    Object v = cellAt(m, k, kName);
                    if (!(v instanceof String s)) {
                        f.kind = ANY;
                        break;
                    }
                    if (!f.dictIndex.containsKey(s)) {
                        if (f.dict.size() >= limit) {
                            f.kind = ANY;
                            break;
                        }
                        f.dictIndex.put(s, f.dict.size());
                        f.dict.add(s);
                    }
                }
                if (f.kind != DICT) {
                    f.dict = null;
                    f.dictIndex = null;
                }
            }
            if (f.kind == PREFIX && f.delta && sampleRows < nMaps) {
                // Prefix deltas need a canonical integer after the prefix in every row, or the
                // writer loses leading zeros or fails. Otherwise keep the prefix, drop the delta.
                String kName = keys.get(k);
                for (int r = sampleRows; r < nMaps; r++) {
                    Map<?, ?> m = maps.get(r);
                    Object v = cellAt(m, k, kName);
                    String s = (String) v;
                    int start = f.prefix != null ? f.prefix.length() : 0;
                    int end = f.suffix != null ? s.length() - f.suffix.length() : s.length();
                    if (start > end || !canonicalInt(s.substring(start, end))) {
                        f.delta = false;
                        break;
                    }
                }
            }
            out.add(f);
        }
        if (o.allowAffine) applyCollapseGuard(out, keys, maps);
        return out;
    }

    // ---- collapse guard: affix hoisting must not leave a column that duplicates another column

    /** Share of rows at which a hoisted column counts as a duplicate of another column. */
    static final double COLLAPSE_THRESHOLD = 0.5;
    private static final int COLLAPSE_SAMPLE_ROWS = 256;

    /**
     * Prefix/suffix hoisting can strip a value down to exactly what another column already shows:
     * {@code id=77, username=user_77, email=employee77@corp.com} becomes the row {@code 77,77,77}.
     * LLMs then read the repeated cells as back-references or indexes and spend their output budget
     * deliberating (observed live: Mistral Large 4 exhausted 500 reasoning tokens on every such call).
     *
     * <p>For every hoisted, non-delta column this tries progressively weaker hoists — prefix and
     * suffix, suffix only, prefix only, none — and keeps the first whose cells match another
     * column's printed cells in fewer than {@link #COLLAPSE_THRESHOLD} of the sampled rows.
     */
    private static void applyCollapseGuard(List<Field> fields, List<String> keys, List<Map<?, ?>> maps) {
        int nRows = Math.min(maps.size(), COLLAPSE_SAMPLE_ROWS);
        if (nRows < 2 || fields.size() < 2) return;
        int nf = fields.size();
        // raw cell values per sampled row; null entry = not a comparable scalar
        String[][] raw = new String[nf][nRows];
        for (int k = 0; k < nf; k++) {
            String key = keys.get(k);
            for (int r = 0; r < nRows; r++) {
                Map<?, ?> m = maps.get(r);
                Object v = cellAt(m, k, key);
                raw[k][r] = (v instanceof String || v instanceof Number || v instanceof Boolean) ? String.valueOf(v) : null;
            }
        }
        for (int k = 0; k < nf; k++) {
            Field f = fields.get(k);
            if (f.kind != PREFIX || f.delta) continue;
            String pfx = f.prefix, sfx = f.suffix;
            boolean hasP = pfx != null && !pfx.isEmpty(), hasS = sfx != null && !sfx.isEmpty();
            String[][] candidates = {
                    {pfx, sfx},
                    hasP && hasS ? new String[]{null, sfx} : null,
                    hasP && hasS ? new String[]{pfx, null} : null,
            };
            boolean kept = false;
            for (String[] cand : candidates) {
                if (cand == null) continue;
                if (!collides(k, cand[0], cand[1], fields, raw, nRows)) {
                    f.prefix = cand[0];
                    f.suffix = cand[1];
                    kept = true;
                    break;
                }
            }
            if (!kept) {
                f.kind = ANY;
                f.prefix = null;
                f.suffix = null;
            }
        }
    }

    private static boolean collides(int k, String pfx, String sfx, List<Field> fields, String[][] raw, int nRows) {
        int limit = (int) Math.ceil(nRows * COLLAPSE_THRESHOLD);
        for (int j = 0; j < fields.size(); j++) {
            if (j == k) continue;
            Field g = fields.get(j);
            if (g.kind != ANY && !(g.kind == PREFIX && !g.delta)) continue; // const/dict/delta/nested cells differ in kind
            int hits = 0;
            for (int r = 0; r < nRows; r++) {
                String mine = stripAffix(raw[k][r], pfx, sfx);
                String theirs = g.kind == PREFIX ? stripAffix(raw[j][r], g.prefix, g.suffix) : raw[j][r];
                if (mine != null && mine.equals(theirs) && ++hits >= limit) return true;
            }
        }
        return false;
    }

    private static String stripAffix(String s, String pfx, String sfx) {
        if (s == null) return null;
        int start = pfx != null ? pfx.length() : 0;
        int end = sfx != null ? s.length() - sfx.length() : s.length();
        if (start > end) return null;
        return s.substring(start, end);
    }

    public static final class CompiledSchema {
        private final String headerPrefix;
        private final Field[] fields;
        private final boolean isFlat;
        private final int nFields;

        public CompiledSchema(String lead, List<Field> fieldsList) {
            this.nFields = fieldsList.size();
            this.fields = fieldsList.toArray(new Field[nFields]);
            StringBuilder hb = new StringBuilder(64);
            hb.append(lead);
            writeSpecs(hb, fieldsList);
            this.headerPrefix = hb.toString();
            boolean flat = true;
            for (Field f : fieldsList) {
                if (f.kind == OBJ || f.kind == ARR) { flat = false; break; }
            }
            this.isFlat = flat;
        }

        public String getHeader() {
            return headerPrefix;
        }

        public Field[] fields() {
            return fields.clone();
        }

        public List<String> getFieldNames() {
            List<String> names = new ArrayList<>(nFields);
            for (Field f : fields) names.add(f.name);
            return names;
        }

        @SuppressWarnings("unchecked")
        public String encode(Object v) {
            if (!(v instanceof List<?> list)) return DocCodec.encode(v);
            for (Object o : list) {
                if (!(o instanceof Map<?, ?>)) return DocCodec.encode(v);
            }
            List<Map<?, ?>> rows = (List<Map<?, ?>>) v;
            int nRows = rows.size();
            int estCapacity = Math.max(128, headerPrefix.length() + nRows * Math.max(24, nFields * 10));
            StringBuilder sb = new StringBuilder(estCapacity);
            sb.append(headerPrefix);
            resetState(Arrays.asList(fields));

            if (isFlat) {
                writeFlatUniformRows(sb, fields, rows);
                return sb.toString();
            }

            for (int r = 0; r < nRows; r++) {
                sb.append('\n');
                writeFields(sb, Arrays.asList(fields), rows.get(r), false, false);
            }
            return sb.toString();
        }

        public boolean isFlat() {
            return isFlat;
        }

        /**
         * Whether this schema can write every row of {@code list} without changing a value. A schema is
         * cached by the first row's key shape, so a later list with the same keys can hold different
         * values: every row must have exactly these keys in this order, and every value must fit its
         * column. Without this check a cached "ORD-" prefix column wrote "X00000" as an empty string.
         */
        boolean accepts(List<?> list) {
            for (Object row : list) {
                if (!(row instanceof Map<?, ?> m) || m.size() != nFields) return false;
                int k = 0;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    Field f = fields[k++];
                    if (!f.name.equals(e.getKey())) return false;
                    Object v = e.getValue();
                    switch (f.kind) {
                        case PREFIX -> { if (!fitsPrefix(f, v)) return false; }
                        case DELTA -> { if (!isWholeNumber(v)) return false; }
                        case ANY -> { }
                        default -> { return false; } // constants and dictionaries are never cached
                    }
                }
            }
            return true;
        }

        /** Whether a value can be written in a prefix column exactly: prefix and suffix match, deltas are canonical integers. */
        private static boolean fitsPrefix(Field f, Object v) {
            if (!(v instanceof String s)) return false;
            if (f.prefix != null && !s.startsWith(f.prefix)) return false;
            if (f.suffix != null && !s.endsWith(f.suffix)) return false;
            int start = f.prefix != null ? f.prefix.length() : 0;
            int end = f.suffix != null ? s.length() - f.suffix.length() : s.length();
            if (start > end) return false;
            return !f.delta || canonicalInt(s.substring(start, end));
        }

        public boolean hasConst() {
            return hasKind(fields, CONST);
        }

        public boolean hasDict() {
            return hasKind(fields, DICT);
        }

        public boolean hasPrefix() {
            return hasKind(fields, PREFIX);
        }

        public boolean hasSuffix() {
            for (Field f : fields) {
                if (f.suffix != null && !f.suffix.isEmpty()) return true;
                if (f.sub != null) {
                    for (Field sf : f.sub) if (sf.suffix != null && !sf.suffix.isEmpty()) return true;
                }
            }
            return false;
        }

        public boolean hasDelta() {
            return hasKind(fields, DELTA);
        }

        private boolean hasKind(Field[] fs, int kind) {
            for (Field f : fs) {
                if (f.kind == kind) return true;
                if (f.sub != null) {
                    Field[] sub = f.sub.toArray(new Field[0]);
                    if (hasKind(sub, kind)) return true;
                }
            }
            return false;
        }
    }

    public static final class ShapeKey {
        private final String[] keys;
        private final Class<?>[] types;
        private final int hash;

        public ShapeKey(String[] keys, Class<?>[] types) {
            this.keys = keys;
            this.types = types;
            int h = Arrays.hashCode(keys);
            h = 31 * h + Arrays.hashCode(types);
            this.hash = h;
        }

        public static ShapeKey of(Map<?, ?> map) {
            int n = map.size();
            String[] keys = new String[n];
            Class<?>[] types = new Class<?>[n];
            int i = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!(e.getKey() instanceof String s)) return null;
                keys[i] = s;
                types[i] = e.getValue() == null ? Object.class : e.getValue().getClass();
                i++;
            }
            return new ShapeKey(keys, types);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ShapeKey other)) return false;
            return this.hash == other.hash && Arrays.equals(keys, other.keys) && Arrays.equals(types, other.types);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private static final Map<Object, CompiledSchema> SCHEMA_CACHE = new java.util.concurrent.ConcurrentHashMap<>(128);

    @SuppressWarnings("unchecked")
    private static String tryEncodeWithMemoizedSchema(List<?> list, Map<?, ?> firstMap) {
        Object cacheKey;
        if (firstMap instanceof SchemaRowMap srm) {
            cacheKey = srm.schema;
        } else {
            cacheKey = ShapeKey.of(firstMap);
        }
        if (cacheKey == null) return null;

        CompiledSchema cached = SCHEMA_CACHE.get(cacheKey);
        if (cached != null && cached.accepts(list)) {
            return cached.encode(list);
        }

        CompiledSchema cs = compile(list);
        if (cs != null && cs.isFlat()) {
            if (!cs.hasConst() && !cs.hasDict() && !cs.hasDelta()) {
                if (SCHEMA_CACHE.size() < 256) {
                    SCHEMA_CACHE.put(cacheKey, cs);
                }
            }
            return cs.encode(list);
        }
        return null;
    }

    public static CompiledSchema compile(Object dataset) {
        if (!(dataset instanceof Collection<?> coll) || coll.isEmpty()) return null;
        for (Object o : coll) {
            if (!(o instanceof Map<?, ?>)) return null;
        }
        List<Map<?, ?>> maps;
        if (coll instanceof List<?> l) {
            maps = (List<Map<?, ?>>) (List<?>) l;
        } else {
            maps = new ArrayList<>(coll.size());
            for (Object o : coll) maps.add((Map<?, ?>) o);
        }
        KeyShape shape = unionKeyShape(maps);
        if (shape == null || shape.keys.isEmpty() || !shape.uniform) return null;
        List<Field> fields = buildFields(maps, new Opts(true, true, true), shape);
        if (fields == null || cellCount(fields) == 0) return null;
        return new CompiledSchema("@", fields);
    }

    @SuppressWarnings("unchecked")
    private static Field buildField(String name, List<Object> vals, Opts o, boolean isFirstColumn) {
        Object firstNonNull = null;
        boolean hasAbsent = false, hasNull = false;
        boolean complex = false;
        for (Object v : vals) {
            if (v == ABSENT) {
                hasAbsent = true;
            } else if (v == null) {
                hasNull = true;
            } else if (firstNonNull == null) {
                firstNonNull = v;
                if (v instanceof Map<?, ?> || v instanceof List<?>) complex = true;
            }
        }

        if (!complex && o.nest()) {
            Field f = new Field(name);
            if (o.opt() && !hasAbsent && vals.size() >= 2) {
                optimizeLeaf(f, vals, o, isFirstColumn);
            }
            return f;
        }

        List<Object> present = new ArrayList<>(vals.size());
        List<Object> nonNull = new ArrayList<>(vals.size());
        for (Object v : vals) {
            if (v == ABSENT) continue;
            present.add(v);
            if (v != null) nonNull.add(v);
        }
        if (o.nest() && !nonNull.isEmpty()) {
            boolean allMaps = true, allLists = true;
            for (Object v : nonNull) {
                if (!(v instanceof Map<?, ?>)) allMaps = false;
                if (!(v instanceof List<?>)) allLists = false;
            }
            if (allMaps) {
                List<Map<?, ?>> ms = new ArrayList<>(nonNull.size());
                for (Object v : nonNull) ms.add((Map<?, ?>) v);
                List<Field> sub = buildFields(ms, o);
                // Compact: an object whose fields are all constant has no cells; it is one constant value
                // (x={a:1}), as Python and TypeScript write it.
                if (sub != null && !sub.isEmpty() && (o.preserveKeys || cellCount(sub) > 0)) {
                    Field f = new Field(name);
                    f.kind = OBJ;
                    f.sub = sub;
                    f.wrapped = hasAbsent || hasNull;
                    o.sawNested = true;
                    return f;
                }
            } else if (allLists) {
                List<Map<?, ?>> elems = new ArrayList<>();
                boolean nullElem = false, bad = false;
                for (Object v : nonNull) {
                    for (Object e : (List<?>) v) {
                        if (e == null) nullElem = true;
                        else if (e instanceof Map<?, ?> em) elems.add(em);
                        else { bad = true; break; }
                    }
                    if (bad) break;
                }
                if (!bad && !elems.isEmpty()) {
                    List<Field> sub = buildFields(elems, o);
                    if (sub != null && !sub.isEmpty() && (o.preserveKeys || cellCount(sub) > 0)) {
                        Field f = new Field(name);
                        f.kind = ARR;
                        f.sub = sub;
                        f.wrapped = nullElem || cellCount(sub) <= 1;
                        o.sawNested = true;
                        return f;
                    }
                }
            }
        }
        Field f = new Field(name);
        if (o.opt() && !hasAbsent && present.size() >= 2) optimizeLeaf(f, present, o, isFirstColumn);
        return f;
    }

    // ---- leaf optimisation: const / delta / dictionary / prefix / suffix

    private static final String BOUNDARY_SEPARATORS = "_-:/.@#";

    public static String snapPrefix(List<?> vals) {
        if (vals.isEmpty() || !(vals.get(0) instanceof String first)) return "";
        String lcp = first;
        for (int i = 1; i < vals.size(); i++) {
            if (!(vals.get(i) instanceof String s)) return "";
            int k = 0, m = Math.min(lcp.length(), s.length());
            while (k < m && lcp.charAt(k) == s.charAt(k)) k++;
            if (k == 0) return "";
            if (k < lcp.length()) lcp = lcp.substring(0, k);
        }
        int best = 0;
        int len = lcp.length();
        for (int i = 0; i < len; i++) {
            char c = lcp.charAt(i);
            if (BOUNDARY_SEPARATORS.indexOf(c) >= 0) {
                best = i + 1;
            } else if (Character.isLetter(c) && i + 1 <= len) {
                boolean allNextDigit = true;
                for (Object v : vals) {
                    String s = (String) v;
                    if (s.length() <= i + 1 || !Character.isDigit(s.charAt(i + 1))) {
                        allNextDigit = false;
                        break;
                    }
                }
                if (allNextDigit) {
                    best = i + 1;
                }
            }
        }
        if (best > 0 && Character.isHighSurrogate(lcp.charAt(best - 1))) best--;
        return lcp.substring(0, best);
    }

    public static String snapSuffix(List<?> vals, int pfxLen) {
        if (vals.isEmpty() || !(vals.get(0) instanceof String first)) return "";
        if (first.length() <= pfxLen) return "";
        String s0 = first.substring(pfxLen);
        int maxK = s0.length();
        for (int i = 1; i < vals.size(); i++) {
            if (!(vals.get(i) instanceof String s)) return "";
            if (s.length() <= pfxLen) return "";
            String cur = s.substring(pfxLen);
            int k = 0;
            int m = Math.min(maxK, cur.length());
            while (k < m && s0.charAt(s0.length() - 1 - k) == cur.charAt(cur.length() - 1 - k)) {
                k++;
            }
            maxK = k;
            if (maxK == 0) return "";
        }
        String commonSuffix = s0.substring(s0.length() - maxK);
        for (int i = 0; i < commonSuffix.length(); i++) {
            if (BOUNDARY_SEPARATORS.indexOf(commonSuffix.charAt(i)) >= 0) {
                return commonSuffix.substring(i);
            }
        }
        return "";
    }

    static boolean isIdentifierColumn(String name, List<?> vals, boolean isFirstColumn) {
        if (name != null) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.equals("id") || lower.equals("key") || lower.equals("uuid") || lower.equals("ref") || lower.equals("sku")
                    || lower.endsWith("_id") || lower.endsWith("_key") || lower.endsWith("_uuid") || lower.endsWith("_ref")) {
                return true;
            }
        }
        if (isFirstColumn && vals != null && !vals.isEmpty()) {
            Set<Object> set = new HashSet<>();
            for (Object v : vals) {
                if (v == null || !set.add(v)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /** The time unit shared by every value in {@code vals[from, to)} when all are canonical timestamps, else -1. */
    private static int timeColumnUnit(List<?> vals, int from, int to) {
        int unit = -1;
        for (int i = from; i < to; i++) {
            if (!(vals.get(i) instanceof String s)) return -1;
            long[] t = DocTime.parse(s);
            if (t == null || (unit >= 0 && t[0] != unit)) return -1;
            unit = (int) t[0];
        }
        return unit;
    }

    private static void optimizeLeaf(Field f, List<Object> vals, Opts o, boolean isFirstColumn) {
        f.trimIntegral = o.preserveKeys;
        Object first = vals.get(0);
        boolean allEq = true;
        for (Object v : vals) if (!Objects.equals(first, v)) { allEq = false; break; }
        if (allEq) {
            f.kind = CONST;
            f.constVal = first;
            return;
        }
        if (o.timeDeltas) {
            int unit = timeColumnUnit(vals, 0, vals.size());
            if (unit >= 0) {
                f.kind = TIME;
                f.timeUnit = unit;
                return;
            }
        }
        boolean allInt = vals.size() >= 4, allStr = true;
        for (Object v : vals) {
            if (allInt && !(v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte)) allInt = false;
            if (allStr && !(v instanceof String)) allStr = false;
            if (!allInt && !allStr) break;
        }
        if (allInt) {
            if (!o.allowDelta) return;
            long[] d = deltas(vals, 0);
            if (d != null) {
                int plain = 0, dc = 0;
                for (Object v : vals) plain += (digits(((Number) v).longValue()) + 2) / 3;
                for (long x : d) dc += (digits(x) + 2) / 3;
                if (dc <= plain * 0.85) {
                    f.kind = DELTA;
                    return;
                }
            }
            return;
        }
        if (!allStr) return;
        int n = vals.size();

        // Fast-path distinct limit check: collect at most 100 distinct strings
        Set<String> distinctSet = new HashSet<>();
        for (Object v : vals) {
            distinctSet.add((String) v);
            if (distinctSet.size() > 99) break;
        }

        // In prompts, dates and timestamps stay whole: a model compares them with the times a question names.
        boolean isIdent = o.preserveKeys && (isIdentifierColumn(f.name, vals, isFirstColumn)
                || quotedByQuestion(vals, o.question) || allDateTimes(vals));
        String pfx = (o.allowAffine && !isIdent) ? snapPrefix(vals) : "";
        String sfx = (o.allowAffine && !isIdent) ? snapSuffix(vals, pfx.length()) : "";
        if (o.preserveKeys && (!pfx.isEmpty() || !sfx.isEmpty()) && strippingLeavesBareNumbers(vals, pfx, sfx)) {
            // Code-like values (ACC_1, CUST_11, TX_100042) are what questions quote back; reducing
            // them to bare numbers made models match the wrong column or answer without the prefix.
            // Fall back to the suffix alone (employee1@corp.com -> employee1), then the prefix alone.
            if (!sfx.isEmpty() && !strippingLeavesBareNumbers(vals, "", sfx)) {
                pfx = "";
            } else if (!pfx.isEmpty() && !sfx.isEmpty() && !strippingLeavesBareNumbers(vals, pfx, "")) {
                sfx = "";
            } else {
                pfx = "";
                sfx = "";
            }
        }

        boolean canDict = o.allowDict && n >= 4 && distinctSet.size() <= 99 && distinctSet.size() * 2 <= n;
        boolean canPrefix = o.allowAffine && !isIdent && n >= 3 && (pfx.length() >= 2 || sfx.length() >= 2);
        if (!canDict && !canPrefix) return;

        double plain = 0;
        for (Object v : vals) plain += tokEstStr((String) v);

        // dictionary / prefix: activate if representation achieves at least 5% net token savings
        double bestCost = plain * 0.95;
        int bestKind = ANY;
        Map<String, Integer> distinct = null;
        if (canDict) {
            distinct = new LinkedHashMap<>();
            for (Object v : vals) distinct.merge((String) v, 1, Integer::sum);
            double dc = 0;
            for (String k : distinct.keySet()) dc += tokEstStr(k) + 1;
            for (Object v : vals) dc += 1;
            if (dc < bestCost) { bestCost = dc; bestKind = DICT; }
        }
        boolean prefixDelta = false;
        if (canPrefix) {
            List<Object> remaining = new ArrayList<>();
            boolean ints = sfx.isEmpty();
            double pc = 0;
            if (!pfx.isEmpty()) pc += tokEst(rawPrefix(pfx)) + 1;
            if (!sfx.isEmpty()) pc += tokEst(rawPrefix(sfx)) + 1;
            for (Object v : vals) {
                String s = (String) v;
                String inner = s.substring(pfx.length(), s.length() - sfx.length());
                if (!canonicalInt(inner)) ints = false;
                remaining.add(inner);
                pc += tokEstStr(inner);
            }
            double pd = Double.MAX_VALUE;
            if (o.allowDelta && ints && !pfx.isEmpty()) {
                List<Object> longs = new ArrayList<>();
                for (Object s : remaining) longs.add(Long.parseLong((String) s));
                long[] d = deltas(longs, 0);
                if (d != null) {
                    pd = tokEst(rawPrefix(pfx)) + 2;
                    for (long x : d) pd += (digits(x) + 2) / 3;
                }
            }
            if (pd < pc && pd < bestCost) { bestCost = pd; bestKind = PREFIX; prefixDelta = true; }
            else if (pc < bestCost) { bestCost = pc; bestKind = PREFIX; prefixDelta = false; }
        }
        if (bestKind == DICT) {
            f.kind = DICT;
            f.dict = new ArrayList<>(distinct.keySet());
            f.dictIndex = new HashMap<>();
            for (int i = 0; i < f.dict.size(); i++) f.dictIndex.put(f.dict.get(i), i);
        } else if (bestKind == PREFIX) {
            f.kind = PREFIX;
            f.prefix = pfx.isEmpty() ? null : pfx;
            f.suffix = sfx.isEmpty() ? null : sfx;
            f.delta = prefixDelta;
        }
    }

    /** True when the question quotes one of the column's values as a whole word. */
    static boolean quotedByQuestion(List<?> vals, String question) {
        if (question == null || question.isEmpty()) return false;
        Set<String> seen = new HashSet<>();
        for (Object v : vals) {
            if (!(v instanceof String s) || s.length() < 2 || !seen.add(s)) continue;
            int from = 0;
            while (true) {
                int at = question.indexOf(s, from);
                if (at < 0) break;
                int end = at + s.length();
                boolean leftOk = at == 0 || !Character.isLetterOrDigit(question.charAt(at - 1));
                boolean rightOk = end == question.length() || !Character.isLetterOrDigit(question.charAt(end));
                if (leftOk && rightOk) return true;
                from = at + 1;
            }
            if (seen.size() > 2000) break;
        }
        return false;
    }

    /** True when removing the affixes would leave a bare number in at least half of the non-null cells. */
    static boolean strippingLeavesBareNumbers(List<?> vals, String pfx, String sfx) {
        int nonNull = 0, numeric = 0;
        for (Object v : vals) {
            if (!(v instanceof String s)) continue;
            nonNull++;
            if (s.length() < pfx.length() + sfx.length()) continue;
            String inner = s.substring(pfx.length(), s.length() - sfx.length());
            if (isBareNumber(inner)) numeric++;
        }
        return nonNull > 0 && numeric * 2 >= nonNull;
    }

    private static boolean isBareNumber(String s) {
        if (s.isEmpty()) return false;
        boolean digit = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') digit = true;
            else if (!(c == '.' || c == '-' || c == '+')) return false;
        }
        return digit;
    }

    private static long[] deltas(List<Object> vals, long start) {
        long[] d = new long[vals.size()];
        long prev = start;
        try {
            for (int i = 0; i < d.length; i++) {
                long cur = ((Number) vals.get(i)).longValue();
                d[i] = Math.subtractExact(cur, prev);
                prev = cur;
            }
        } catch (ArithmeticException e) {
            return null;
        }
        return d;
    }

    /** A value a delta column can hold exactly: an integer type, or a whole double within the exact range. */
    private static boolean isWholeNumber(Object v) {
        if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) return true;
        if (v instanceof Double d) return d == Math.rint(d) && Math.abs(d) < 9.007199254740992E15 && !(d == 0 && 1 / d < 0);
        return false;
    }

    private static boolean canonicalInt(String s) {
        int n = s.length();
        if (n == 0 || n > 17) return false;
        if (n > 1 && s.charAt(0) == '0') return false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static int digits(long x) {
        if (x == Long.MIN_VALUE) return 20;
        int n = x < 0 ? 1 : 0;
        long a = Math.abs(x);
        do { n++; a /= 10; } while (a != 0);
        return n;
    }

    private static int tokEstStr(String s) {
        if (s == null || s.isEmpty()) return 1;
        int cost = tokEst(s);
        if (needsQuoteRaw(s, false, false)) cost += 2;
        return cost;
    }

    /** Calibrated BPE cost model used to decide whether a transform is worth it. */
    private static int tokEst(String s) {
        if (s == null || s.isEmpty()) return 0;
        int tokens = 0, i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            int j = i;
            if (c >= '0' && c <= '9') {
                while (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
                tokens += (j - i + 2) / 3;
            } else if (Character.isLetter(c)) {
                while (j < n && Character.isLetter(s.charAt(j))) j++;
                tokens += Math.max(1, (j - i + 2) / 4);
            } else if (Character.isWhitespace(c)) {
                j++;
            } else {
                j++;
                tokens++;
            }
            i = j;
        }
        return Math.max(1, tokens);
    }

    private static int cellCount(List<Field> fields) {
        int c = 0;
        for (Field f : fields) {
            if (f.kind == CONST) continue;
            if (f.kind == OBJ && !f.wrapped) c += cellCount(f.sub);
            else c++;
        }
        return c;
    }

    // ---- header writer

    private static void writeSpecs(StringBuilder sb, List<Field> fields) {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) sb.append(',');
            Field f = fields.get(i);
            writeKey(sb, f.name);
            switch (f.kind) {
                case OBJ -> {
                    if (f.wrapped) sb.append('?');
                    sb.append('{');
                    writeSpecs(sb, f.sub);
                    sb.append('}');
                }
                case ARR -> {
                    sb.append("[]");
                    if (f.wrapped) sb.append('?');
                    sb.append('{');
                    writeSpecs(sb, f.sub);
                    sb.append('}');
                }
                case CONST -> {
                    sb.append('=');
                    writeInline(sb, f.constVal, false, false);
                }
                case DICT -> {
                    sb.append('@');
                    for (int k = 0; k < f.dict.size(); k++) {
                        if (k > 0) sb.append(';');
                        writeRawString(sb, f.dict.get(k), false, false);
                    }
                }
                case PREFIX -> {
                    if (f.prefix != null && !f.prefix.isEmpty()) {
                        sb.append('^').append(rawPrefix(f.prefix));
                    }
                    if (f.suffix != null && !f.suffix.isEmpty()) {
                        sb.append('$').append(rawPrefix(f.suffix));
                    }
                    if (f.delta) sb.append('+');
                }
                case DELTA -> sb.append('+');
                case TIME -> sb.append(f.timeUnit == DocTime.MILLIS ? "+t3" : "+t");
                default -> { }
            }
        }
    }

    private static String rawPrefix(String p) {
        StringBuilder sb = new StringBuilder();
        if (needsQuoteRaw(p, false, true)) quote(sb, p); else sb.append(p);
        return sb.toString();
    }

    private static String quotedRaw(String s) {
        StringBuilder sb = new StringBuilder();
        writeRawString(sb, s, false, false);
        return sb.toString();
    }

    // ---- row writer

    private static boolean writeFields(StringBuilder sb, List<Field> fields, Map<?, ?> m, boolean started, boolean inWrap) {
        for (Field f : fields) {
            if (f.kind == CONST) continue;
            Object v = m.get(f.name);
            if (v == null && !m.containsKey(f.name)) v = ABSENT;
            switch (f.kind) {
                case OBJ -> {
                    if (!f.wrapped) {
                        started = writeFields(sb, f.sub, (Map<?, ?>) v, started, inWrap);
                    } else {
                        if (started) sb.append(',');
                        started = true;
                        if (v == ABSENT) break;
                        if (v == null) { sb.append('~'); break; }
                        sb.append('(');
                        writeFields(sb, f.sub, (Map<?, ?>) v, false, true);
                        sb.append(')');
                    }
                }
                case ARR -> {
                    if (started) sb.append(',');
                    started = true;
                    if (v == ABSENT) break;
                    if (v == null) { sb.append('~'); break; }
                    sb.append('[');
                    int i = 0;
                    for (Object e : (List<?>) v) {
                        if (i++ > 0) sb.append(';');
                        if (f.wrapped) {
                            if (e == null) { sb.append('~'); continue; }
                            sb.append('(');
                            writeFields(sb, f.sub, (Map<?, ?>) e, false, true);
                            sb.append(')');
                        } else {
                            writeFields(sb, f.sub, (Map<?, ?>) e, false, inWrap);
                        }
                    }
                    sb.append(']');
                }
                default -> {
                    if (started) sb.append(',');
                    started = true;
                    if (v == ABSENT) break;
                    if (f.rleRepeat && !inWrap && f.kind == ANY && f.prevVal != null && Objects.equals(f.prevVal, v) && isRepeatShorter(v)) {
                        sb.append('^');
                    } else {
                        writeLeaf(sb, f, v, inWrap);
                        if (f.rleRepeat) f.prevVal = v;
                    }
                }
            }
        }
        return started;
    }

    /**
     * Whether writing the ditto mark '^' for a repeated value is worth it. Booleans never are:
     * BPE tokenizers merge ",true" and ",false" into one token, while ",^," splits into two or
     * three, so a ditto mark on a boolean costs more tokens than the value it replaces
     * (measured on the 200 playground cases: -12,790 tokens, no case worse). Same rule in all SDKs.
     */
    private static boolean isRepeatShorter(Object v) {
        if (v instanceof String s) {
            return s.length() > 1 || needsQuoteValue(s, false, false);
        }
        if (v instanceof Boolean) return false;
        if (v instanceof Number n) {
            if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) {
                long l = n.longValue();
                return l <= -10 || l >= 10;
            }
            if (n instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15) {
                // written as an integer (spec 2.3 rule 1.1), so the integer rule applies
                return d <= -10 || d >= 10;
            }
            return true;
        }
        return false;
    }

    private static void writeLeaf(StringBuilder sb, Field f, Object v, boolean inWrap) {
        switch (f.kind) {
            case DICT -> sb.append(f.dictIndex.get((String) v));
            case PREFIX -> {
                if (v == null) {
                    sb.append('~');
                    return;
                }
                String s = (String) v;
                int start = f.prefix != null ? f.prefix.length() : 0;
                int end = f.suffix != null ? s.length() - f.suffix.length() : s.length();
                if (start > end || start > s.length() || end < 0) {
                    writeRawString(sb, s, inWrap, false);
                    return;
                }
                String suf = s.substring(start, end);
                if (f.delta) {
                    long cur = Long.parseLong(suf);
                    sb.append(cur - f.prev);
                    f.prev = cur;
                } else if (!suf.isEmpty() && (suf.charAt(0) == '~' || suf.charAt(0) == '^')) {
                    // Readers take a leading '~' as null and a lone '^' as "same as above" in affix columns too
                    quote(sb, suf);
                } else {
                    writeRawString(sb, suf, inWrap, false);
                }
            }
            case DELTA -> {
                long cur = ((Number) v).longValue();
                sb.append(cur - f.prev);
                f.prev = cur;
            }
            case TIME -> {
                long cur = DocTime.value((String) v, f.timeUnit); // checked when the column form was chosen
                sb.append(cur - f.prev);
                f.prev = cur;
            }
            default -> {
                if (f.trimIntegral && v instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15 && !(d == 0 && 1 / d < 0)) {
                    sb.append(d.longValue());
                } else {
                    writeInline(sb, v, inWrap, false);
                }
            }
        }
    }

    // ---- inline values

    private static void writeInline(StringBuilder sb, Object v, boolean inWrap, boolean top) {
        if (v == null) { sb.append('~'); return; }
        if (v instanceof String s) { writeString(sb, s, inWrap, top); return; }
        if (v instanceof Integer i) { sb.append(i.intValue()); return; }
        if (v instanceof Long l) { sb.append(l.longValue()); return; }
        if (v instanceof Double d) {
            appendInlineDouble(sb, d);
            return;
        }
        if (v instanceof Boolean b) { sb.append(b ? "true" : "false"); return; }
        if (v instanceof Short s) { sb.append(s.shortValue()); return; }
        if (v instanceof Byte b) { sb.append(b.byteValue()); return; }
        if (v instanceof BigInteger || v instanceof BigDecimal || v instanceof Float) {
            // Exactly the number types supports() accepts; any other Number subclass throws below,
            // so CompactFormatCodec can encode optimistically and fall back without a pre-check.
            DocEscaper.appendNumToken(sb, (Number) v);
            return;
        }
        if (v instanceof double[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                appendInlineDouble(sb, arr[i]);
            }
            sb.append(']');
            return;
        }
        if (v instanceof int[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(arr[i]);
            }
            sb.append(']');
            return;
        }
        if (v instanceof long[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(arr[i]);
            }
            sb.append(']');
            return;
        }
        if (v instanceof float[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                DocEscaper.appendNumToken(sb, arr[i]);
            }
            sb.append(']');
            return;
        }
        if (v instanceof boolean[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(arr[i] ? "true" : "false");
            }
            sb.append(']');
            return;
        }
        if (v instanceof Object[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                writeInline(sb, arr[i], inWrap, false);
            }
            sb.append(']');
            return;
        }
        if (v instanceof Collection<?> c) {
            sb.append('[');
            int i = 0;
            for (Object e : c) {
                if (i++ > 0) sb.append(',');
                writeInline(sb, e, inWrap, false);
            }
            sb.append(']');
            return;
        }
        if (v instanceof Map<?, ?> m) {
            sb.append('{');
            int i = 0;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (i++ > 0) sb.append(',');
                writeKey(sb, (String) e.getKey());
                sb.append(':');
                writeInline(sb, e.getValue(), inWrap, false);
            }
            sb.append('}');
            return;
        }
        throw new IllegalArgumentException("Unsupported value: " + v.getClass());
    }

    private static String numToken(Number n) {
        return DocEscaper.numToken(n);
    }

    private static void writeString(StringBuilder sb, String s, boolean inWrap, boolean top) {
        DocEscaper.writeString(sb, s, inWrap, top);
    }

    /** Strings that are never interpreted (dictionary entries, prefix and suffix cells, row keys). */
    private static void writeRawString(StringBuilder sb, String s, boolean inWrap, boolean top) {
        DocEscaper.writeRawString(sb, s, inWrap, top);
    }

    public static final boolean[] UNSAFE_PLAIN = DocEscaper.UNSAFE_PLAIN;
    public static final boolean[] UNSAFE_WRAP = DocEscaper.UNSAFE_WRAP;

    private static boolean unsafeChar(char ch, boolean inWrap) {
        return DocEscaper.unsafeChar(ch, inWrap);
    }

    private static boolean needsQuoteRaw(String s, boolean inWrap, boolean prefix) {
        return DocEscaper.needsQuoteRaw(s, inWrap, prefix);
    }

    private static boolean needsQuoteValue(String s, boolean inWrap, boolean top) {
        return DocEscaper.needsQuoteValue(s, inWrap, top);
    }

    private static boolean looksNumeric(String s) {
        return DocEscaper.looksNumeric(s);
    }

    private static boolean isDigit(char c) {
        return DocEscaper.isDigit(c);
    }

    private static void writeKey(StringBuilder sb, String k) {
        DocEscaper.writeKey(sb, k);
    }

    public static String quote(String s) {
        return DocEscaper.quote(s);
    }

    public static void quote(StringBuilder sb, String s) {
        DocEscaper.quote(sb, s);
    }

    // ------------------------------------------------------------------ decode

    private static final class Cursor extends DocCursor {
        Cursor(String s, int maxDepth, int maxCollection) {
            super(s, maxDepth, maxCollection);
        }

        Cursor(String s, int maxDepth, int maxCollection, long maxExpansion) {
            super(s, maxDepth, maxCollection, maxExpansion);
        }
    }

    /** The length of s[start, end) without the spaces and tabs at its end (rule 8.1: text as written). */
    private static int writtenSize(String s, int start, int end) {
        while (end > start && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '\t')) end--;
        return end - start;
    }

    /** Whitespace between tokens means nothing, as in JSON: spaces and tabs, and line breaks inside brackets. */
    private static void skipWs(Cursor c, boolean newlines) {
        String s = c.s;
        int n = s.length(), p = c.p;
        // Fast exit: whitespace is at most ' ', so the usual next character ends this in one comparison
        if (p >= n || s.charAt(p) > ' ') return;
        while (p < n) {
            char ch = s.charAt(p);
            if (ch == ' ' || ch == '\t' || (newlines && (ch == '\n' || ch == '\r'))) p++;
            else break;
        }
        c.p = p;
    }

    private static int trimEnd(String s, int st, int end) {
        if (end == st || s.charAt(end - 1) > ' ') return end;
        while (end > st && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '\t')) end--;
        return end;
    }

    private static boolean firstNonSpaceIsAt(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r') return ch == '@';
        }
        return false;
    }

    /** Decode with the default limits every SDK and the spec use: depth 64, 100,000 items per collection. */
    public static Object decode(String text) {
        return decode(text, com.jdogo.api.JDogoConfig.DEFAULT_MAX_DEPTH, com.jdogo.api.JDogoConfig.DEFAULT_MAX_COLLECTION_SIZE);
    }

    public static Object decode(String text, int maxDepth, int maxCollection) {
        return decode(text, maxDepth, maxCollection, DocCursor.DEFAULT_MAX_EXPANSION);
    }

    /** Decode with the given limits; maxExpansion bounds the characters copied by constants, dictionaries, prefixes, suffixes and '^'. */
    public static Object decode(String text, int maxDepth, int maxCollection, long maxExpansion) {
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1); // a byte-order mark is not part of the document
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) end--;
        String s = end == text.length() ? text : text.substring(0, end);
        if (s.isBlank()) return null; // empty or whitespace only reads as nothing
        Cursor c = new Cursor(s, maxDepth, maxCollection, maxExpansion);
        if (!firstNonSpaceIsAt(s)) {
            Object v = parseValue(c, false, true);
            if (v == ABSENT) throw c.err("empty value");
            if (!c.eof()) throw c.err("unexpected trailing data");
            return v;
        }
        c.p = 1;
        if (s.startsWith("[]", 1)) {
            c.p = 3;
            List<Object> rows = new ArrayList<>();
            while (!c.eof()) {
                c.expect('\n');
                if (rows.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
                List<Object> row = new ArrayList<>();
                while (true) {
                    Object v = parseValue(c, false, false);
                    if (v == ABSENT) throw c.err("empty matrix cell");
                    row.add(v);
                    if (!c.eof() && c.peek() == ',') { c.p++; continue; }
                    break;
                }
                rows.add(row);
            }
            return rows;
        }
        if (s.startsWith(":", 1)) {
            // Hybrid rows: "@:a,b" then per line the a,b cells, then " name=value" for each other field.
            c.p = 2;
            List<String> dense = new ArrayList<>();
            while (!c.eof() && c.peek() != '\n') {
                int st = c.p;
                while (!c.eof() && c.peek() != ',' && c.peek() != '\n') c.p++;
                dense.add(c.s.substring(st, c.p));
                if (!c.eof() && c.peek() == ',') c.p++;
            }
            List<Object> rows = new ArrayList<>();
            while (!c.eof()) {
                c.expect('\n');
                if (rows.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 0; i < dense.size(); i++) {
                    if (i > 0) c.expect(',');
                    row.put(dense.get(i), readHybridScalar(c, true));
                }
                boolean first = dense.isEmpty();
                while (!c.eof() && c.peek() != '\n') {
                    if (!first) c.expect(' ');
                    first = false;
                    int st = c.p;
                    while (!c.eof() && c.peek() != '=' && c.peek() != ' ' && c.peek() != '\n') c.p++;
                    String key = c.s.substring(st, c.p);
                    if (key.isEmpty()) throw c.err("empty field name");
                    c.expect('=');
                    row.put(key, readHybridScalar(c, false));
                }
                rows.add(row);
            }
            return rows;
        }
        int mode = 0; // 0 list, 1 object, 2 keyed
        if (s.startsWith("=", 1)) { mode = 1; c.p = 2; }
        else if (s.startsWith("{}", 1)) { mode = 2; c.p = 3; }
        List<Field> fields = parseSpecs(c);
        resetState(fields);
        SchemaRowMap.RowSchema schema = schemaFor(fields);
        Field[] fArray = fields.toArray(new Field[fields.size()]);
        if (mode == 0) {
            List<Object> rows = new ArrayList<>();
            while (!c.eof()) {
                c.expect('\n');
                if (rows.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
                c.started = false;
                rows.add(parseFieldsToMap(c, fArray, schema, false));
            }
            return rows;
        }
        if (mode == 1) {
            c.expect('\n');
            c.started = false;
            Map<String, Object> row = parseFieldsToMap(c, fArray, schema, false);
            if (!c.eof()) throw c.err("unexpected trailing data");
            return row;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        while (!c.eof()) {
            c.expect('\n');
            if (out.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
            skipWs(c, false);
            String key = readRaw(c, false);
            c.started = true;
            out.put(key, parseFieldsToMap(c, fArray, schema, false));
        }
        return out;
    }

    /**
     * Event-driven streaming parser using JDogoVisitor for O(1) memory consumption.
     */
    public static void parse(String text, JDogoVisitor visitor) {
        if (visitor == null) throw new IllegalArgumentException("visitor must not be null");
        visitor.onDocumentStart();
        if (text == null || text.isEmpty()) {
            visitor.onScalarOrTree(null);
            visitor.onDocumentEnd();
            return;
        }
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) end--;
        String s = end == text.length() ? text : text.substring(0, end);
        if (s.isEmpty()) {
            visitor.onScalarOrTree(null);
            visitor.onDocumentEnd();
            return;
        }
        Cursor c = new Cursor(s, com.jdogo.api.JDogoConfig.DEFAULT_MAX_DEPTH, com.jdogo.api.JDogoConfig.DEFAULT_MAX_COLLECTION_SIZE);
        if (!firstNonSpaceIsAt(s)) {
            Object v = parseValue(c, false, true);
            visitor.onScalarOrTree(v == ABSENT ? null : v);
            visitor.onDocumentEnd();
            return;
        }
        c.p = 1;
        if (s.startsWith("[]", 1) || s.startsWith(":", 1)) {
            Object matrix = decode(text);
            visitor.onScalarOrTree(matrix);
            visitor.onDocumentEnd();
            return;
        }
        int mode = 0; // 0 list, 1 object, 2 keyed
        if (s.startsWith("=", 1)) { mode = 1; c.p = 2; }
        else if (s.startsWith("{}", 1)) { mode = 2; c.p = 3; }
        List<Field> fields = parseSpecs(c);
        resetState(fields);
        List<String> names = new ArrayList<>(fields.size());
        for (Field f : fields) names.add(f.name);
        visitor.onHeader(names);

        SchemaRowMap.RowSchema schema = schemaFor(fields);
        Field[] fArray = fields.toArray(new Field[fields.size()]);
        long rowIdx = 0;
        while (!c.eof()) {
            c.expect('\n');
            visitor.onRowStart(rowIdx);
            c.started = false;
            Map<String, Object> row = parseFieldsToMap(c, fArray, schema, false);
            int colIdx = 0;
            for (String name : names) {
                visitor.onCell(colIdx++, row.get(name));
            }
            visitor.onRowEnd(rowIdx++);
            if (mode == 1) break;
        }
        visitor.onDocumentEnd();
    }

    public static List<Field> parseHeaderSpecs(String headerLine) {
        // Only a line ending is removed: a key or constant may end in a space.
        String s = headerLine.endsWith("\r") ? headerLine.substring(0, headerLine.length() - 1) : headerLine;
        if (!s.startsWith("@")) throw new IllegalArgumentException("Header must start with '@': " + headerLine);
        Cursor c = new Cursor(s, 64, 1_000_000);
        c.p = 1;
        if (s.startsWith("=", 1)) c.p = 2;
        else if (s.startsWith("{}", 1)) c.p = 3;
        List<Field> fields = parseSpecs(c);
        if (!c.eof()) throw c.err("unexpected text after the header");
        resetState(fields);
        return fields;
    }

    public static SchemaRowMap.RowSchema schemaFor(List<Field> fields) {
        String[] names = new String[fields.size()];
        for (int i = 0; i < fields.size(); i++) names[i] = fields.get(i).name;
        return new SchemaRowMap.RowSchema(names);
    }

    public static Map<String, Object> parseSingleRow(String line, List<Field> fields, int maxDepth) {
        return parseSingleRow(line, fields, schemaFor(fields), maxDepth);
    }

    public static Map<String, Object> parseSingleRow(String line, List<Field> fields, SchemaRowMap.RowSchema schema, int maxDepth) {
        return parseSingleRow(line, fields, schema, maxDepth, com.jdogo.api.JDogoConfig.DEFAULT_MAX_COLLECTION_SIZE);
    }

    /** One table row; lists inside it are held to maxCollection items, as DocCodec.decode holds them. */
    public static Map<String, Object> parseSingleRow(String line, List<Field> fields, SchemaRowMap.RowSchema schema, int maxDepth, int maxCollection) {
        return parseSingleRow(line, fields, schema, maxDepth, maxCollection, DocCursor.DEFAULT_MAX_EXPANSION);
    }

    /** One table row, with the expansion limit applied to this row alone (spec 2.3.2 rule 8.2, streaming readers). */
    public static Map<String, Object> parseSingleRow(String line, List<Field> fields, SchemaRowMap.RowSchema schema, int maxDepth, int maxCollection, long maxExpansion) {
        String s = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
        Cursor c = new Cursor(s, maxDepth, maxCollection, maxExpansion);
        c.started = false;
        Map<String, Object> row = parseFieldsToMap(c, fields.toArray(new Field[fields.size()]), schema, false);
        if (!c.eof()) throw c.err("unexpected trailing data in row");
        return row;
    }

    private static Map<String, Object> parseFieldsToMap(Cursor c, Field[] fields, SchemaRowMap.RowSchema schema, boolean inWrap) {
        int n = fields.length;
        Object[] values = new Object[n];
        long presentMask = 0L;
        BitSet largeMask = n > 64 ? new BitSet(n) : null;

        for (int i = 0; i < n; i++) {
            Field f = fields[i];
            switch (f.kind) {
                case CONST -> {
                    c.copy(f.constSize);
                    values[i] = copy(f.constVal);
                    if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                }
                case OBJ -> {
                    if (!f.wrapped) {
                        Map<String, Object> sub = new LinkedHashMap<>();
                        parseFields(c, f.sub, sub, inWrap);
                        values[i] = sub;
                        if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                    } else {
                        sepIn(c);
                        if (atStop(c, inWrap)) break;
                        if (atNullToken(c, inWrap)) {
                            c.p++;
                            values[i] = null;
                            if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                            break;
                        }
                        c.expect('(');
                        c.enter();
                        Map<String, Object> sub = new LinkedHashMap<>();
                        boolean prevStarted = c.started;
                        c.started = false;
                        parseFields(c, f.sub, sub, true);
                        c.started = prevStarted;
                        c.leave();
                        c.expect(')');
                        values[i] = sub;
                        if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                    }
                }
                case ARR -> {
                    sepIn(c);
                    if (atStop(c, inWrap)) break;
                    if (atNullToken(c, inWrap)) {
                        c.p++;
                        values[i] = null;
                        if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                        break;
                    }
                    c.expect('[');
                    c.enter();
                    List<Object> list = new ArrayList<>();
                    if (!c.eof() && c.peek() == ']') {
                        c.p++;
                    } else {
                        while (true) {
                            if (list.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
                            if (f.wrapped) {
                                if (atNullToken(c, true)) { c.p++; list.add(null); }
                                else {
                                    c.expect('(');
                                    Map<String, Object> el = new LinkedHashMap<>();
                                    boolean prevStarted = c.started;
                                    c.started = false;
                                    parseFields(c, f.sub, el, true);
                                    c.started = prevStarted;
                                    c.expect(')');
                                    list.add(el);
                                }
                            } else {
                                Map<String, Object> el = new LinkedHashMap<>();
                                boolean prevStarted = c.started;
                                c.started = false;
                                parseFields(c, f.sub, el, inWrap);
                                c.started = prevStarted;
                                list.add(el);
                            }
                            if (!c.eof() && c.peek() == ';') { c.p++; continue; }
                            c.expect(']');
                            break;
                        }
                    }
                    c.leave();
                    values[i] = list;
                    if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                }
                default -> {
                    sepIn(c);
                    Object v = parseLeaf(c, f, inWrap);
                    if (v != ABSENT) {
                        values[i] = v;
                        if (largeMask != null) largeMask.set(i); else presentMask |= (1L << i);
                    }
                }
            }
        }
        if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, false);
        return largeMask != null ? new SchemaRowMap(schema, values, largeMask) : new SchemaRowMap(schema, values, presentMask);
    }

    // ---- header parser

    private static List<Field> parseSpecs(Cursor c) {
        c.enter();
        List<Field> fields = new ArrayList<>();
        while (true) {
            fields.add(parseSpec(c));
            if (!c.eof() && c.peek() == ',') { c.p++; continue; }
            break;
        }
        c.leave();
        return fields;
    }

    private static Field parseSpec(Cursor c) {
        String name;
        skipWs(c, false);
        if (!c.eof() && c.peek() == '"') {
            name = readQuoted(c);
            skipWs(c, false);
        } else {
            int st = c.p;
            while (!c.eof() && "{[?=@+^$,}\n\r".indexOf(c.peek()) < 0) c.p++;
            int end = trimEnd(c.s, st, c.p);
            // An empty name is written quoted (""); a bare one is a broken header ("@", "@{}", "@a{}", "@,b"),
            // rejected as the Python and TypeScript decoders reject it.
            if (end == st) throw c.err("expected a field name");
            name = DocCursor.internSub(c.s, st, end);
        }
        Field f = new Field(name);
        if (c.eof()) return f;
        char ch = c.peek();
        switch (ch) {
            case '{' -> {
                c.p++;
                f.kind = OBJ;
                f.sub = parseSpecs(c);
                c.expect('}');
            }
            case '?' -> {
                c.p++;
                c.expect('{');
                f.kind = OBJ;
                f.wrapped = true;
                f.sub = parseSpecs(c);
                c.expect('}');
            }
            case '[' -> {
                c.p++;
                c.expect(']');
                if (!c.eof() && c.peek() == '?') { c.p++; f.wrapped = true; }
                c.expect('{');
                f.kind = ARR;
                f.sub = parseSpecs(c);
                c.expect('}');
            }
            case '=' -> {
                c.p++;
                skipWs(c, false);
                int st = c.p;
                Object v = parseValueRaw(c, false);
                if (v == ABSENT) throw c.err("empty constant");
                f.constSize = writtenSize(c.s, st, c.p);
                skipWs(c, false);
                f.kind = CONST;
                f.constVal = v;
            }
            case '@' -> {
                c.p++;
                f.kind = DICT;
                f.dict = new ArrayList<>();
                f.dictSizes = new ArrayList<>();
                while (true) {
                    int st = c.p;
                    f.dict.add(readRaw(c, false));
                    f.dictSizes.add(writtenSize(c.s, st, c.p));
                    if (!c.eof() && c.peek() == ';') { c.p++; continue; }
                    break;
                }
            }
            case '^', '$', '+' -> {
                while (!c.eof() && (c.peek() == '^' || c.peek() == '$' || c.peek() == '+')) {
                    char mod = c.peek();
                    if (mod == '^') {
                        c.p++;
                        f.kind = PREFIX;
                        int st = c.p;
                        if (!c.eof() && c.peek() == '"') {
                            f.prefix = readQuoted(c);
                        } else {
                            while (!c.eof() && "+,}\n\r;$".indexOf(c.peek()) < 0) c.p++;
                            f.prefix = c.s.substring(st, trimEnd(c.s, st, c.p));
                        }
                        f.affixSize += writtenSize(c.s, st, c.p);
                    } else if (mod == '$') {
                        c.p++;
                        f.kind = PREFIX;
                        int st = c.p;
                        if (!c.eof() && c.peek() == '"') {
                            f.suffix = readQuoted(c);
                        } else {
                            while (!c.eof() && "+,}\n\r;^".indexOf(c.peek()) < 0) c.p++;
                            f.suffix = c.s.substring(st, trimEnd(c.s, st, c.p));
                        }
                        f.affixSize += writtenSize(c.s, st, c.p);
                    } else if (mod == '+') {
                        c.p++;
                        if (!c.eof() && c.peek() == 't') {
                            // '+t' / '+t3' (spec 2.2): a column of UTC timestamps stored as differences. It stands alone.
                            if (f.kind == PREFIX) throw c.err("'+t' cannot follow a prefix or suffix");
                            c.p++;
                            f.timeUnit = DocTime.SECONDS;
                            if (!c.eof() && c.peek() == '3') {
                                c.p++;
                                f.timeUnit = DocTime.MILLIS;
                            }
                            f.kind = TIME;
                            if (!c.eof() && (c.peek() == '^' || c.peek() == '$' || c.peek() == '+')) {
                                throw c.err("'+t' takes no other modifier");
                            }
                            break;
                        }
                        if (f.kind == PREFIX) {
                            f.delta = true;
                        } else {
                            f.kind = DELTA;
                        }
                    }
                }
            }
            default -> { }
        }
        return f;
    }

    // ---- row parser

    public static final boolean[] STOP_NORMAL = DocEscaper.STOP_NORMAL;
    public static final boolean[] STOP_WRAP = DocEscaper.STOP_WRAP;

    /** The ',' before every cell after the first, with the spaces and tabs around it (local variables only: this runs per cell). */
    private static void sepIn(Cursor c) {
        String s = c.s;
        int p = c.p, n = s.length();
        char ch;
        if (c.started) {
            while (p < n && ((ch = s.charAt(p)) == ' ' || ch == '\t')) p++;
            if (p < n && s.charAt(p) == ',') {
                p++;
            } else {
                c.p = p;
                c.expect(','); // throws the usual "expected ','" error
            }
        }
        c.started = true;
        while (p < n && ((ch = s.charAt(p)) == ' ' || ch == '\t')) p++;
        c.p = p;
    }

    private static boolean atStop(Cursor c, boolean inWrap) {
        if (c.p >= c.s.length()) return true;
        char ch = c.s.charAt(c.p);
        return ch < 128 && (inWrap ? STOP_WRAP[ch] : STOP_NORMAL[ch]);
    }

    private static boolean atNullToken(Cursor c, boolean inWrap) {
        if (c.eof() || c.peek() != '~') return false;
        c.p++;
        boolean stop = atStop(c, inWrap);
        c.p--;
        return stop;
    }

    private static void parseFields(Cursor c, List<Field> fields, Map<String, Object> out, boolean inWrap) {
        for (Field f : fields) {
            switch (f.kind) {
                case CONST -> {
                    c.copy(f.constSize);
                    out.put(f.name, copy(f.constVal));
                }
                case OBJ -> {
                    if (!f.wrapped) {
                        Map<String, Object> sub = new LinkedHashMap<>();
                        parseFields(c, f.sub, sub, inWrap);
                        out.put(f.name, sub);
                    } else {
                        sepIn(c);
                        if (atStop(c, inWrap)) break;
                        if (atNullToken(c, inWrap)) { c.p++; out.put(f.name, null); break; }
                        c.expect('(');
                        c.enter();
                        Map<String, Object> sub = new LinkedHashMap<>();
                        boolean prevStarted = c.started;
                        c.started = false;
                        parseFields(c, f.sub, sub, true);
                        c.started = prevStarted;
                        c.leave();
                        c.expect(')');
                        out.put(f.name, sub);
                    }
                }
                case ARR -> {
                    sepIn(c);
                    if (atStop(c, inWrap)) break;
                    if (atNullToken(c, inWrap)) { c.p++; out.put(f.name, null); break; }
                    c.expect('[');
                    c.enter();
                    List<Object> list = new ArrayList<>();
                    if (!c.eof() && c.peek() == ']') {
                        c.p++;
                    } else {
                        while (true) {
                            if (list.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
                            if (f.wrapped) {
                                if (atNullToken(c, true)) { c.p++; list.add(null); }
                                else {
                                    c.expect('(');
                                    Map<String, Object> el = new LinkedHashMap<>();
                                    boolean prevStarted = c.started;
                                    c.started = false;
                                    parseFields(c, f.sub, el, true);
                                    c.started = prevStarted;
                                    c.expect(')');
                                    list.add(el);
                                }
                            } else {
                                Map<String, Object> el = new LinkedHashMap<>();
                                boolean prevStarted = c.started;
                                c.started = false;
                                parseFields(c, f.sub, el, inWrap);
                                c.started = prevStarted;
                                list.add(el);
                            }
                            if (!c.eof() && c.peek() == ';') { c.p++; continue; }
                            c.expect(']');
                            break;
                        }
                    }
                    c.leave();
                    out.put(f.name, list);
                }
                default -> {
                    sepIn(c);
                    Object v = parseLeaf(c, f, inWrap);
                    if (v != ABSENT) out.put(f.name, v);
                }
            }
        }
        if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, false);
    }

    private static Object parseLeaf(Cursor c, Field f, boolean inWrap) {
        switch (f.kind) {
            case DICT -> {
                if (atStop(c, inWrap)) return ABSENT;
                int p = c.p;
                String s = c.s;
                int len = s.length();
                int idx = 0;
                int st = p;
                while (p < len) {
                    char ch = s.charAt(p);
                    if (ch >= '0' && ch <= '9') {
                        // Stop growing once past the dictionary: a long index ("111111111111") overflowed int and
                        // went negative, which threw IndexOutOfBoundsException instead of a parse error.
                        if (idx <= f.dict.size()) idx = idx * 10 + (ch - '0');
                        p++;
                    } else break;
                }
                if (p == st) throw c.err("expected dictionary index");
                c.p = p;
                if (idx < 0 || idx >= f.dict.size()) throw c.err("dictionary index out of range");
                c.copy(f.dictSizes.get(idx));
                return f.dict.get(idx);
            }
            case DELTA -> {
                if (atStop(c, inWrap)) return ABSENT;
                long d = readLong(c);
                f.prev = addDelta(c, f.prev, d);
                return numFromLong(f.prev);
            }
            case TIME -> {
                if (atStop(c, inWrap)) return ABSENT;
                long d = readLong(c);
                long cur = addDelta(c, f.prev, d);
                if (f.timeFormatter == null) f.timeFormatter = new DocTime.ColumnFormatter();
                String text = f.timeFormatter.format(f.timeUnit, cur);
                if (text == null) throw c.err("timestamp out of range");
                f.prev = cur;
                return text;
            }
            case PREFIX -> {
                if (atStop(c, inWrap)) return ABSENT;
                if (!c.eof() && c.peek() == '~') {
                    c.p++;
                    return null;
                }
                c.copy(f.affixSize);
                String pfx = f.prefix != null ? f.prefix : "";
                String sfx = f.suffix != null ? f.suffix : "";
                if (f.delta) {
                    long d = readLong(c);
                    f.prev = addDelta(c, f.prev, d);
                    return pfx + f.prev + sfx;
                }
                return pfx + readRaw(c, inWrap) + sfx;
            }
            default -> {
                if (atStop(c, inWrap)) return ABSENT;
                if (!inWrap && c.peek() == '^') {
                    int q = c.p + 1;
                    while (q < c.s.length() && (c.s.charAt(q) == ' ' || c.s.charAt(q) == '\t')) q++;
                    if (q >= c.s.length() || (c.s.charAt(q) < 128 && STOP_NORMAL[c.s.charAt(q)])) {
                        c.p++;
                        c.copy(f.prevSize);
                        return f.prevVal;
                    }
                }
                int st = c.p;
                Object v = parseValueRaw(c, inWrap);
                if (v != ABSENT) {
                    f.prevVal = v;
                    f.prevSize = writtenSize(c.s, st, c.p);
                    if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, false);
                }
                return v;
            }
        }
    }

    private static long readLong(Cursor c) {
        int p = c.p;
        String s = c.s;
        int len = s.length();
        boolean neg = false;
        if (p < len && s.charAt(p) == '-') { neg = true; p++; }
        int st = p;
        long val = 0;
        while (p < len) {
            char ch = s.charAt(p);
            if (ch >= '0' && ch <= '9') {
                // A difference past 64 bits is an error, not a silently wrapped value (no writer produces one).
                if (val > (Long.MAX_VALUE - (ch - '0')) / 10) throw c.err("integer out of range");
                val = val * 10 + (ch - '0');
                p++;
            } else break;
        }
        if (p == st) throw c.err("expected integer");
        c.p = p;
        return neg ? -val : val;
    }

    /** prev + d, or a parse error when the running value leaves the 64-bit range (it used to wrap around). */
    private static long addDelta(Cursor c, long prev, long d) {
        try {
            return Math.addExact(prev, d);
        } catch (ArithmeticException e) {
            throw c.err("integer out of range");
        }
    }

    private static Object numFromLong(long l) {
        if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) return (int) l;
        return l;
    }

    /** A string token that is never classified: quoted or bare up to the next delimiter. */
    private static String readRaw(Cursor c, boolean inWrap) {
        if (!c.eof() && c.peek() == '"') return readQuoted(c);
        int st = c.p;
        boolean[] stop = inWrap ? STOP_WRAP : STOP_NORMAL;
        int p = DocCursor.scanToStop(c.s, st, c.s.length(), stop);
        c.p = p;
        return DocCursor.internSub(c.s, st, trimEnd(c.s, st, p));
    }

    private static Object parseValue(Cursor c, boolean inWrap) {
        // Table cells: sepIn has already skipped the spaces before the cell
        Object v = parseValueRaw(c, inWrap);
        if (v != ABSENT && c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, false);
        return v;
    }

    private static final java.util.regex.Pattern V1_OBJECT = java.util.regex.Pattern.compile("\\{[^{}:\"]*=");

    /**
     * Whether text carries a marker only the 1.x format writes: a '@' header with '|'-separated rows, a
     * {key=value} object, or the special headers '@', '@empty[]' and '@nulls[n]'. Readers fall back to the
     * 1.x reader only for such text, so malformed input is an error rather than invented values.
     */
    public static boolean looksV1(String text) {
        int i = 0, n = text.length();
        while (i < n && (text.charAt(i) == '\uFEFF' || text.charAt(i) <= ' ')) i++;
        if (i >= n || text.charAt(i) != '@') return false;
        int nl = text.indexOf('\n', i);
        String first = (nl < 0 ? text.substring(i) : text.substring(i, nl)).stripTrailing();
        if (first.equals("@") || first.startsWith("@empty[]") || first.startsWith("@nulls[")) return true;
        if (nl < 0) return false;
        String rest = text.substring(nl + 1);
        return rest.indexOf('|') >= 0 || V1_OBJECT.matcher(rest).find();
    }

    /** A bare token read the slow way: literals, numbers, otherwise the text itself. */
    private static Object classifyToken(String tok) {
        switch (tok) {
            case "~", "null" -> { return null; }
            case "true" -> { return Boolean.TRUE; }
            case "false" -> { return Boolean.FALSE; }
            default -> { return looksNumeric(tok) ? parseNumber(tok) : tok; }
        }
    }

    /** One value, with the whitespace around it skipped (line breaks too when {@code newlines}, inside brackets). */
    private static Object parseValue(Cursor c, boolean inWrap, boolean newlines) {
        if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, newlines);
        Object v = parseValueRaw(c, inWrap);
        if (v != ABSENT && c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, newlines);
        return v;
    }

    private static Object parseValueRaw(Cursor c, boolean inWrap) {
        if (atStop(c, inWrap)) return ABSENT;
        char ch = c.peek();
        if (ch == '"') return readQuoted(c);
        if (ch == '[') {
            c.p++;
            c.enter();
            List<Object> list = new ArrayList<>();
            if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
            if (!c.eof() && c.peek() == ']') {
                c.p++;
            } else {
                while (true) {
                    if (list.size() >= c.maxCollection) throw new DocLimitException("Maximum collection size exceeded: " + c.maxCollection);
                    Object v = parseValueRaw(c, inWrap); // whitespace before it is already skipped
                    if (v == ABSENT) throw c.err("empty array element");
                    list.add(v);
                    if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
                    // ',' is what this codec writes; ';' is accepted too, because the Python and
                    // TypeScript SDKs wrote inline list items with ';' before they were aligned.
                    if (!c.eof() && (c.peek() == ',' || c.peek() == ';')) {
                        c.p++;
                        if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
                        if (!c.eof() && c.peek() == ']') throw c.err("empty array element");
                        continue;
                    }
                    c.expect(']');
                    break;
                }
            }
            c.leave();
            return list;
        }
        if (ch == '{') {
            c.p++;
            c.enter();
            Map<String, Object> map = new LinkedHashMap<>();
            if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
            if (!c.eof() && c.peek() == '}') {
                c.p++;
            } else {
                while (true) {
                    String key;
                    if (!c.eof() && c.peek() == '"') {
                        key = readQuoted(c);
                        if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
                    } else {
                        int st = c.p;
                        while (!c.eof() && c.peek() != ':') c.p++;
                        int end = c.p;
                        while (end > st && Character.isWhitespace(c.s.charAt(end - 1))) end--;
                        key = DocCursor.internSub(c.s, st, end);
                    }
                    c.expect(':');
                    if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
                    Object v = parseValueRaw(c, inWrap);
                    if (v == ABSENT) throw c.err("empty object value");
                    map.put(key, v);
                    if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
                    if (!c.eof() && c.peek() == ',') {
                        c.p++;
                        if (c.p < c.s.length() && c.s.charAt(c.p) <= ' ') skipWs(c, true);
                        // "{a:1,}" and "{a:x,}b:1}": a trailing comma, rejected as in Python and TypeScript
                        // (an unquoted key never starts with '}': writers quote such keys).
                        if (!c.eof() && c.peek() == '}') throw c.err("trailing comma in object");
                        continue;
                    }
                    c.expect('}');
                    break;
                }
            }
            c.leave();
            return map;
        }

        int st = c.p;
        boolean[] stop = inWrap ? STOP_WRAP : STOP_NORMAL;
        String s = c.s;
        int len = s.length();
        int p = st;
        boolean isNeg = false;
        if (p < len && s.charAt(p) == '-') {
            isNeg = true;
            p++;
        }
        int digitStart = p;
        boolean allDigits = true;
        long intVal = 0;
        boolean hasFloat = false;
        while (p < len) {
            char c0 = s.charAt(p);
            if (c0 < 128 && stop[c0]) break;
            if (allDigits) {
                if (c0 >= '0' && c0 <= '9') {
                    if (p - digitStart < 18) {
                        intVal = intVal * 10 + (c0 - '0');
                    } else {
                        allDigits = false;
                    }
                } else if (c0 == '.' || c0 == 'e' || c0 == 'E') {
                    allDigits = false;
                    hasFloat = true;
                } else {
                    allDigits = false;
                    p = DocCursor.scanToStop(s, p + 1, len, stop);
                    break;
                }
            } else if (c0 == '.' || c0 == 'e' || c0 == 'E') {
                hasFloat = true;
            }
            p++;
        }
        c.p = p;
        int tokLen = p - st;
        if (tokLen == 0) return ABSENT;
        if (s.charAt(p - 1) <= ' ') { // "1 " is the number 1, as in JSON (checked inline: this runs per token)
            int tEnd = trimEnd(s, st, p);
            if (tEnd != p) return classifyToken(DocCursor.internSub(s, st, tEnd));
        }

        if (allDigits && p > digitStart) {
            long finalVal = isNeg ? -intVal : intVal;
            if (finalVal >= Integer.MIN_VALUE && finalVal <= Integer.MAX_VALUE) {
                return (int) finalVal;
            }
            return finalVal;
        }

        if (tokLen == 1 && s.charAt(st) == '~') return null;
        if (tokLen == 4) {
            if (s.charAt(st) == 't' && s.charAt(st + 1) == 'r' && s.charAt(st + 2) == 'u' && s.charAt(st + 3) == 'e') return Boolean.TRUE;
            if (s.charAt(st) == 'n' && s.charAt(st + 1) == 'u' && s.charAt(st + 2) == 'l' && s.charAt(st + 3) == 'l') return null;
        } else if (tokLen == 5) {
            if (s.charAt(st) == 'f' && s.charAt(st + 1) == 'a' && s.charAt(st + 2) == 'l' && s.charAt(st + 3) == 's' && s.charAt(st + 4) == 'e') return Boolean.FALSE;
        }

        String tok = DocCursor.internSub(s, st, p);
        if (hasFloat && looksNumeric(tok)) return parseNumber(tok);
        if (looksNumeric(tok)) return parseNumber(tok);
        return tok;
    }

    private static Object parseNumber(String tok) {
        boolean integer = true;
        for (int i = 0; i < tok.length(); i++) {
            char ch = tok.charAt(i);
            if (ch == '.' || ch == 'e' || ch == 'E') { integer = false; break; }
        }
        if (integer) {
            if (tok.length() <= 18) return numFromLong(Long.parseLong(tok));
            BigInteger bi = new BigInteger(tok);
            if (bi.bitLength() <= 63) return numFromLong(bi.longValue());
            return bi;
        }
        if (tok.length() <= 15) {
            try {
                double d = Double.parseDouble(tok);
                if (!Double.isInfinite(d) && !Double.isNaN(d)) {
                    BigDecimal bd = new BigDecimal(tok);
                    if (BigDecimal.valueOf(d).compareTo(bd) == 0) return d;
                    return bd;
                }
            } catch (Exception ignored) {}
        }
        BigDecimal bd = new BigDecimal(tok);
        double d = bd.doubleValue();
        if (Double.isInfinite(d)) {
            // Same as the Python and TypeScript readers: a number no double can hold is an error, not BigDecimal
            throw new IllegalArgumentException("number out of range: " + (tok.length() > 40 ? tok.substring(0, 40) : tok));
        }
        if (!Double.isNaN(d) && new BigDecimal(Double.toString(d)).compareTo(bd) == 0) return d;
        return bd;
    }

    private static String readQuoted(Cursor c) {
        c.expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (c.eof()) throw c.err("unterminated string");
            char ch = c.s.charAt(c.p++);
            if (ch == '"') break;
            if (ch != '\\') { sb.append(ch); continue; }
            if (c.eof()) throw c.err("bad escape");
            char e = c.s.charAt(c.p++);
            switch (e) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'u' -> {
                    if (c.p + 4 > c.s.length()) throw c.err("bad unicode escape");
                    // Exactly four hex digits, as JSON: Integer.parseInt also takes a sign ("\\u+001f").
                    int code = 0;
                    for (int k = 0; k < 4; k++) {
                        int d = Character.digit(c.s.charAt(c.p + k), 16);
                        if (d < 0 || c.s.charAt(c.p + k) > 'f') throw c.err("bad unicode escape");
                        code = code * 16 + d;
                    }
                    sb.append((char) code);
                    c.p += 4;
                }
                default -> throw c.err("bad escape \\" + e);
            }
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static Object copy(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) out.put((String) e.getKey(), copy(e.getValue()));
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object o : l) out.add(copy(o));
            return out;
        }
        return v;
    }
}
