package com.jdogo.core.doc;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Reactive, chunk-by-chunk streaming writer for JDogo tabular documents.
 *
 * <p>Enables streaming database cursors, API responses, or LLM agent outputs
 * directly into an {@link OutputStream} or {@link Writer} row-by-row with minimal
 * heap memory and instant line-by-line flushing.
 */
public final class JDogoStreamWriter implements AutoCloseable, Flushable {

    private final Writer out;
    private final boolean autoFlush;
    private final boolean rleRepeat;
    private List<String> fieldNames;
    private Object[] prevVals;
    private DocCodec.Field[] fields;
    private boolean headerWritten = false;
    private long rowCount = 0;

    public JDogoStreamWriter(Writer out) {
        this(out, false, true);
    }

    public JDogoStreamWriter(Writer out, boolean autoFlush) {
        this(out, autoFlush, true);
    }

    public JDogoStreamWriter(Writer out, boolean autoFlush, boolean rleRepeat) {
        this.out = (out instanceof BufferedWriter bw) ? bw : new BufferedWriter(out, 16384);
        this.autoFlush = autoFlush;
        this.rleRepeat = rleRepeat;
    }

    public JDogoStreamWriter(OutputStream out) {
        this(new OutputStreamWriter(out, StandardCharsets.UTF_8), false, true);
    }

    public JDogoStreamWriter(OutputStream out, boolean autoFlush) {
        this(new OutputStreamWriter(out, StandardCharsets.UTF_8), autoFlush, true);
    }

    public JDogoStreamWriter(OutputStream out, boolean autoFlush, boolean rleRepeat) {
        this(new OutputStreamWriter(out, StandardCharsets.UTF_8), autoFlush, rleRepeat);
    }

    public JDogoStreamWriter writeHeader(String... names) throws IOException {
        return writeHeader(Arrays.asList(names));
    }

    public JDogoStreamWriter writeHeader(List<String> names) throws IOException {
        if (headerWritten) throw new IllegalStateException("Header has already been written");
        if (names.isEmpty()) throw new IllegalArgumentException("a table needs at least one column");
        if (new HashSet<>(names).size() != names.size()) throw new IllegalArgumentException("column names must be unique");
        this.fieldNames = new ArrayList<>(names);
        this.prevVals = new Object[names.size()];
        Arrays.fill(this.prevVals, NO_VALUE);

        StringBuilder sb = new StringBuilder("@");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(',');
            DocEscaper.writeKey(sb, names.get(i)); // keys such as "a,b" or "$ref" are quoted, as the codec writes them
        }
        out.write(sb.toString());
        headerWritten = true;
        if (autoFlush) out.flush();
        return this;
    }

    public JDogoStreamWriter writeHeader(DocCodec.CompiledSchema schema) throws IOException {
        if (headerWritten) throw new IllegalStateException("Header has already been written");
        if (schema == null) throw new IllegalArgumentException("schema must not be null");
        this.fieldNames = new ArrayList<>(schema.getFieldNames());
        this.prevVals = new Object[fieldNames.size()];
        Arrays.fill(this.prevVals, NO_VALUE);
        this.fields = schema.fields();
        out.write(schema.getHeader());
        headerWritten = true;
        if (autoFlush) out.flush();
        return this;
    }

    public JDogoStreamWriter writeRow(Map<String, ?> row) throws IOException {
        if (!headerWritten) {
            writeHeader(new ArrayList<>(row.keySet()));
        }
        for (Object k : row.keySet()) {
            if (!fieldNames.contains(k)) throw new IllegalArgumentException("row has a key that is not a column: " + k);
        }
        if (fieldNames.size() == 1 && !row.containsKey(fieldNames.get(0))) {
            // The row would be a blank line, which every reader skips.
            throw new IllegalArgumentException("a row with none of the columns cannot be written in a one-column table");
        }
        out.write('\n');
        boolean started = false;
        for (int i = 0; i < fieldNames.size(); i++) {
            String name = fieldNames.get(i);
            Object v = row.get(name);
            if (started) out.write(',');
            started = true;

            if (v == null && !row.containsKey(name)) {
                continue;
            }
            emitValue(v, i);
        }
        rowCount++;
        if (autoFlush) out.flush();
        return this;
    }

    public JDogoStreamWriter writeRow(Object... values) throws IOException {
        if (!headerWritten) {
            throw new IllegalStateException("writeHeader must be called before writeRow(values...)");
        }
        out.write('\n');
        boolean started = false;
        int n = Math.min(values.length, fieldNames != null ? fieldNames.size() : values.length);
        for (int i = 0; i < n; i++) {
            Object v = values[i];
            if (started) out.write(',');
            started = true;
            emitValue(v, i);
        }
        rowCount++;
        if (autoFlush) out.flush();
        return this;
    }

    private void emitValue(Object v, int colIdx) throws IOException {
        if (v == null) {
            out.write('~');
            if (prevVals != null && colIdx < prevVals.length) prevVals[colIdx] = null;
            return;
        }

        Object prev = prevVals != null && colIdx < prevVals.length ? prevVals[colIdx] : NO_VALUE;
        if (rleRepeat && prev != NO_VALUE && prev != null && Objects.equals(prev, v) && isRepeatShorter(v)) {
            out.write('^');
            return;
        }

        // Strings, doubles and every other type use the codec's own cell writer, so number-like strings ("007"),
        // "", "null", line breaks, NaN and exponents are written exactly as DocCodec.encode writes them.
        if (fields != null && colIdx >= 0 && colIdx < fields.length) {
            out.write(DocCodec.writeLeafCell(fields[colIdx], v));
        } else if (v instanceof Integer i) {
            writeInt(out, i.intValue());
        } else if (v instanceof Long l) {
            writeLong(out, l.longValue());
        } else if (v instanceof Boolean b) {
            out.write(b ? "true" : "false");
        } else {
            out.write(DocCodec.encodeInline(v));
        }

        if (rleRepeat && prevVals != null && colIdx < prevVals.length) {
            prevVals[colIdx] = v;
        }
    }

    /** Marks a column with no value written yet (null is a value: the decoder repeats it for '^'). */
    private static final Object NO_VALUE = new Object();

    /** Same rule as DocCodec.isRepeatShorter: never for booleans; integers from two digits; other numbers always. */
    private static boolean isRepeatShorter(Object v) {
        if (v instanceof String s) return s.length() > 1 || DocEscaper.needsQuoteValue(s, false, false);
        if (v instanceof Boolean) return false;
        if (v instanceof Number n) {
            if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) {
                long l = n.longValue();
                return l <= -10 || l >= 10;
            }
            return true;
        }
        return false;
    }

    private static final char[] DIGITS = "0123456789".toCharArray();

    private static void writeInt(Writer out, int v) throws IOException {
        if (v == Integer.MIN_VALUE) {
            out.write("-2147483648");
            return;
        }
        if (v < 0) {
            out.write('-');
            v = -v;
        }
        if (v < 10) {
            out.write(DIGITS[v]);
            return;
        }
        char[] buf = new char[11];
        int charPos = 11;
        while (v > 0) {
            buf[--charPos] = DIGITS[v % 10];
            v /= 10;
        }
        out.write(buf, charPos, 11 - charPos);
    }

    private static void writeLong(Writer out, long v) throws IOException {
        if (v == Long.MIN_VALUE) {
            out.write("-9223372036854775808");
            return;
        }
        if (v < 0) {
            out.write('-');
            v = -v;
        }
        if (v < 10) {
            out.write(DIGITS[(int) v]);
            return;
        }
        char[] buf = new char[20];
        int charPos = 20;
        while (v > 0) {
            buf[--charPos] = DIGITS[(int) (v % 10)];
            v /= 10;
        }
        out.write(buf, charPos, 20 - charPos);
    }

    public long getRowCount() {
        return rowCount;
    }

    @Override
    public void flush() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        out.flush();
        out.close();
    }
}
