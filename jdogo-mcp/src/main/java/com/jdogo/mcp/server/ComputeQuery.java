package com.jdogo.mcp.server;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.jdogo.ai.compute.JDogoCompute;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code jdogo_compute} tool: an exact answer over a JSON table, checked independently, that never calls an
 * incomplete or wrong answer verified. The same rules as {@code jdogo_ctx} query in {@code @jdogo/mcp-proxy} 4.2.0:
 * every result says {@code complete: true|false}; a check that passed over input with values left out reads
 * {@code "incomplete: <why>"} instead of {@code "passed"}; whole numbers written as text with more than 15 digits are
 * added exactly to a {@code sum}; and numbers no double holds in range ({@code 1e400}, {@code 1e-400}) stay text, as
 * written, so they cannot turn into a wrong total.
 */
public final class ComputeQuery {
    private ComputeQuery() {}

    private static final JsonFactory JSON = new JsonFactory();

    /** A whole number kept as text because it has more than 15 digits (never a code such as "00042"). */
    static final Pattern LONG_WHOLE_TEXT = Pattern.compile("-?[1-9]\\d{15,}");
    private static final Pattern WHOLE_TEXT = Pattern.compile("-?\\d+");
    private static final Pattern NON_NUMERIC = Pattern.compile("(?i)non-numeric|mixed text and numbers");
    private static final Pattern AGG = Pattern.compile(
            "(?i)^(avg|sum|min|max|median)\\s*\\(\\s*([A-Za-z_][A-Za-z0-9_.]*)\\s*\\)(?:\\s+where\\s+(.+))?$");
    private static final Pattern SUM = Pattern.compile("(?i)^\\s*sum\\s*\\(");
    private static final long MAX_SAFE = (1L << 53) - 1;

    /**
     * Reads JSON into lists, maps, strings, booleans and numbers. Whole numbers become {@code Long} or
     * {@code BigInteger} (exact); other numbers become a {@code Double} when it is finite and not a non-zero value
     * that reads as zero, and otherwise stay text exactly as written.
     */
    public static Object readJson(String json) throws IOException {
        try (JsonParser p = JSON.createParser(json)) {
            JsonToken t = p.nextToken();
            if (t == null) throw new IOException("No JSON value");
            Object v = read(p, t);
            if (p.nextToken() != null) throw new IOException("Unexpected text after the JSON value");
            return v;
        }
    }

    private static Object read(JsonParser p, JsonToken t) throws IOException {
        switch (t) {
            case START_ARRAY -> {
                List<Object> list = new ArrayList<>();
                JsonToken n;
                while ((n = p.nextToken()) != JsonToken.END_ARRAY) list.add(read(p, n));
                return list;
            }
            case START_OBJECT -> {
                Map<String, Object> map = new LinkedHashMap<>();
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    String key = p.currentName();
                    map.put(key, read(p, p.nextToken()));
                }
                return map;
            }
            case VALUE_STRING -> { return p.getText(); }
            case VALUE_TRUE -> { return Boolean.TRUE; }
            case VALUE_FALSE -> { return Boolean.FALSE; }
            case VALUE_NULL -> { return null; }
            case VALUE_NUMBER_INT -> {
                BigInteger b = p.getBigIntegerValue();
                return b.bitLength() < 64 ? (Object) b.longValue() : b;
            }
            case VALUE_NUMBER_FLOAT -> {
                String text = p.getText();
                double d = Double.parseDouble(text);
                if (!Double.isFinite(d) || (d == 0 && new BigDecimal(text).signum() != 0)) return text;
                return d;
            }
            default -> throw new IOException("Unexpected JSON token " + t);
        }
    }

    /** Runs {@code expr} over {@code data} and returns the tool's result object. */
    public static Map<String, Object> run(String expr, Object data) {
        List<?> rows = data instanceof List<?> l ? l : data instanceof Map<?, ?> m ? List.of(m) : null;
        JDogoCompute.ComputeResult res = JDogoCompute.runCompute(expr, data);
        if (!res.ok() && rows != null && res.error() != null && NON_NUMERIC.matcher(res.error()).find()) {
            Map<String, Object> recovered = withoutNonNumbers(expr.trim(), rows);
            if (recovered != null) return recovered;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", res.ok());
        out.put("value", SUM.matcher(expr).find() ? sumTotal(res.value()) : res.value());
        if (!res.ok()) {
            out.put("error", res.error());
            return out;
        }
        List<String> reasons = new ArrayList<>(); // no reason yet: the input is the whole table the caller sent
        out.put("matched_rows", res.matchedRows());
        out.put("total_rows", rows == null ? 0 : rows.size());
        out.put("complete", reasons.isEmpty());
        out.put("verified", qualifyVerification(JDogoCompute.verifyResult(expr, data, res.value()), reasons));
        return out;
    }

    /** A check that passed over incomplete input is reported as incomplete, never as an unqualified "passed". */
    static String qualifyVerification(String verification, List<String> reasons) {
        return !reasons.isEmpty() && "passed".equals(verification) ? "incomplete: " + String.join("; ", reasons) : verification;
    }

    /**
     * An aggregate over a column with values that are not numbers ("N/A", a number kept as text): computed over the
     * numbers, with the values left out counted and the answer marked incomplete; a {@code sum} adds whole numbers
     * kept as text exactly instead of leaving them out. Null when the query is not such an aggregate.
     */
    private static Map<String, Object> withoutNonNumbers(String expr, List<?> rows) {
        Matcher am = AGG.matcher(expr);
        if (!am.matches()) return null;
        String aggName = am.group(1).toLowerCase(java.util.Locale.ROOT);
        String col = am.group(2);
        String where = am.group(3);
        List<Object> skippedRows = new ArrayList<>();
        List<Object> cleanedRows = new ArrayList<>();
        for (Object r : rows) {
            Object v = valueAt(r, col);
            if (v == null || (v instanceof Number n && !(v instanceof Boolean) && finite(n))) cleanedRows.add(r);
            else skippedRows.add(r);
        }
        if (skippedRows.isEmpty() || cleanedRows.isEmpty()) return null;
        JDogoCompute.ComputeResult clean = JDogoCompute.runCompute(expr, cleanedRows);
        if (!clean.ok()) return null;

        // the skipped values the query's filter would have matched; past 10,000 skipped rows only their number is
        // known (from two counts), and none is added in
        List<Object> skippedValues = null;
        int skippedCount = skippedRows.size();
        if (where == null) {
            skippedValues = new ArrayList<>();
            for (Object r : skippedRows) skippedValues.add(valueAt(r, col));
        } else if (skippedRows.size() <= 10_000) {
            skippedValues = new ArrayList<>();
            for (Object r : skippedRows) {
                JDogoCompute.ComputeResult c = JDogoCompute.runCompute("count where " + where, List.of(r));
                if (c.ok() && c.value() instanceof Number n && n.doubleValue() == 1) skippedValues.add(valueAt(r, col));
            }
        } else {
            JDogoCompute.ComputeResult all = JDogoCompute.runCompute("count where " + where, rows);
            JDogoCompute.ComputeResult cleanCount = JDogoCompute.runCompute("count where " + where, cleanedRows);
            if (all.ok() && cleanCount.ok() && all.value() instanceof Number a && cleanCount.value() instanceof Number b) {
                skippedCount = (int) Math.max(0, a.longValue() - b.longValue());
            }
        }
        if (skippedValues != null) skippedCount = skippedValues.size();

        String baseVerification = JDogoCompute.verifyResult(expr, cleanedRows, clean.value());
        List<String> reasons = new ArrayList<>();
        BigInteger cleanTotal = wholeTotal(clean.value());
        boolean canAddExactly = "sum".equals(aggName) && skippedValues != null && !skippedValues.isEmpty()
                && skippedValues.stream().allMatch(v -> v instanceof String s && LONG_WHOLE_TEXT.matcher(s).matches())
                && cleanTotal != null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        if (canAddExactly) {
            BigInteger total = cleanTotal;
            for (Object v : skippedValues) total = total.add(new BigInteger((String) v));
            out.put("value", exactInteger(total));
            out.put("matched_rows", clean.matchedRows() + skippedCount);
            out.put("added_exactly_from_text", skippedCount);
            out.put("total_rows", rows.size());
            out.put("complete", true);
            out.put("verified", qualifyVerification(baseVerification, reasons));
            return out;
        }
        if (skippedCount > 0) {
            reasons.add(skippedCount == 1 ? "1 value is not a number and was left out"
                    : skippedCount + " values are not numbers and were left out");
        }
        out.put("value", clean.value());
        out.put("matched_rows", clean.matchedRows());
        out.put("skipped_non_numeric", skippedCount);
        out.put("total_rows", rows.size());
        out.put("complete", reasons.isEmpty());
        out.put("verified", qualifyVerification(baseVerification, reasons));
        return out;
    }

    private static boolean finite(Number n) {
        return !(n instanceof Double || n instanceof Float) || Double.isFinite(n.doubleValue());
    }

    /** The clean total as an exact integer: a double that is a safe integer, or whole digits; else null. */
    private static BigInteger wholeTotal(Object v) {
        if (v instanceof String s) return WHOLE_TEXT.matcher(s).matches() ? new BigInteger(s) : null;
        if (v instanceof Double d && Double.isFinite(d) && d == Math.rint(d) && Math.abs(d) <= MAX_SAFE) {
            return BigInteger.valueOf(d.longValue());
        }
        return null;
    }

    /**
     * A sum's total as the tool writes it: a whole total past 2^53 that a double happens to hold exactly is written as
     * its digits ("9007199254740994"), as {@code @jdogo/mcp-proxy} does, not as 9.007199254740994E15.
     */
    private static Object sumTotal(Object v) {
        if (v instanceof Double d && Double.isFinite(d) && d == Math.rint(d) && Math.abs(d) > MAX_SAFE) {
            return new BigDecimal(d).toBigInteger().toString();
        }
        return v;
    }

    /** An exact integer total as a number when every JSON reader holds it exactly, else its digits. */
    static Object exactInteger(BigInteger t) {
        return t.bitLength() < 64 && Math.abs(t.longValue()) <= MAX_SAFE ? (Object) t.longValue() : t.toString();
    }

    private static Object valueAt(Object row, String path) {
        Object cur = row;
        for (String key : path.split("\\.", -1)) {
            if (!(cur instanceof Map<?, ?> m)) return null;
            cur = m.get(key);
        }
        return cur;
    }
}
