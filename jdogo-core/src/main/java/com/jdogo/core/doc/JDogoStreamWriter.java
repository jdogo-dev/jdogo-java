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
        this.fieldNames = new ArrayList<>(names);
        this.prevVals = new Object[names.size()];

        out.write('@');
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) out.write(',');
            out.write(names.get(i));
        }
        headerWritten = true;
        if (autoFlush) out.flush();
        return this;
    }

    public JDogoStreamWriter writeHeader(DocCodec.CompiledSchema schema) throws IOException {
        if (headerWritten) throw new IllegalStateException("Header has already been written");
        if (schema == null) throw new IllegalArgumentException("schema must not be null");
        this.fieldNames = new ArrayList<>(schema.getFieldNames());
        this.prevVals = new Object[fieldNames.size()];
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

        if (rleRepeat && prevVals != null && colIdx < prevVals.length && prevVals[colIdx] != null && Objects.equals(prevVals[colIdx], v) && isRepeatShorter(v)) {
            out.write('^');
            return;
        }

        if (v instanceof String s) {
            writeDirectString(out, s);
        } else if (v instanceof Integer i) {
            writeInt(out, i.intValue());
        } else if (v instanceof Long l) {
            writeLong(out, l.longValue());
        } else if (v instanceof Double d) {
            out.write(d.toString());
        } else if (v instanceof Boolean b) {
            out.write(b ? "true" : "false");
        } else if (v instanceof Float f) {
            out.write(f.toString());
        } else if (v instanceof Short s) {
            writeInt(out, s.intValue());
        } else if (v instanceof Byte b) {
            writeInt(out, b.intValue());
        } else if (fields != null && colIdx >= 0 && colIdx < fields.length) {
            out.write(DocCodec.writeLeafCell(fields[colIdx], v));
        } else {
            out.write(DocCodec.encodeInline(v));
        }

        if (rleRepeat && prevVals != null && colIdx < prevVals.length) {
            prevVals[colIdx] = v;
        }
    }

    private static boolean isRepeatShorter(Object v) {
        if (v instanceof String s) return s.length() > 1;
        if (v instanceof Boolean) return true;
        if (v instanceof Number n) {
            long l = n.longValue();
            return l <= -10 || l >= 10;
        }
        return false;
    }

    private static void writeDirectString(Writer out, String s) throws IOException {
        if (s.isEmpty()) {
            out.write("\"\"");
            return;
        }
        int len = s.length();
        boolean needsQuote = false;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == ',' || c == '[' || c == ']' || c == '{' || c == '}' || c == '"' || c == '\\' || c == ';') {
                needsQuote = true;
                break;
            }
        }
        if (!needsQuote && (s.equals("~") || s.equals("^") || s.equals("true") || s.equals("false") || s.equals("null"))) {
            needsQuote = true;
        }
        if (!needsQuote) {
            out.write(s);
            return;
        }
        out.write('"');
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c == '"') out.write("\\\"");
            else if (c == '\\') out.write("\\\\");
            else if (c == '\n') out.write("\\n");
            else if (c == '\r') out.write("\\r");
            else if (c == '\t') out.write("\\t");
            else out.write(c);
        }
        out.write('"');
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
