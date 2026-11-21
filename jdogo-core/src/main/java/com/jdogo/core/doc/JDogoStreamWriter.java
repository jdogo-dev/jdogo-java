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
    private List<String> fieldNames;
    private Object[] prevVals;
    private boolean headerWritten = false;
    private long rowCount = 0;

    public JDogoStreamWriter(Writer out) {
        this(out, false);
    }

    public JDogoStreamWriter(Writer out, boolean autoFlush) {
        this.out = (out instanceof BufferedWriter bw) ? bw : new BufferedWriter(out, 16384);
        this.autoFlush = autoFlush;
    }

    public JDogoStreamWriter(OutputStream out) {
        this(new OutputStreamWriter(out, StandardCharsets.UTF_8), false);
    }

    public JDogoStreamWriter(OutputStream out, boolean autoFlush) {
        this(new OutputStreamWriter(out, StandardCharsets.UTF_8), autoFlush);
    }

    public synchronized JDogoStreamWriter writeHeader(String... names) throws IOException {
        return writeHeader(Arrays.asList(names));
    }

    public synchronized JDogoStreamWriter writeHeader(List<String> names) throws IOException {
        if (headerWritten) throw new IllegalStateException("Header has already been written");
        this.fieldNames = new ArrayList<>(names);
        this.prevVals = new Object[names.size()];

        StringBuilder sb = new StringBuilder("@");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(names.get(i));
        }
        out.write(sb.toString());
        headerWritten = true;
        if (autoFlush) out.flush();
        return this;
    }

    public synchronized JDogoStreamWriter writeHeader(DocCodec.CompiledSchema schema) throws IOException {
        if (headerWritten) throw new IllegalStateException("Header has already been written");
        out.write(schema.getHeader());
        headerWritten = true;
        if (autoFlush) out.flush();
        return this;
    }

    public synchronized JDogoStreamWriter writeRow(Map<String, ?> row) throws IOException {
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

    public synchronized JDogoStreamWriter writeRow(Object... values) throws IOException {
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

        if (prevVals != null && colIdx < prevVals.length && prevVals[colIdx] != null && Objects.equals(prevVals[colIdx], v) && isRepeatShorter(v)) {
            out.write('^');
            return;
        }

        if (v instanceof String s) {
            out.write(formatString(s));
        } else if (v instanceof Boolean b) {
            out.write(b ? "true" : "false");
        } else if (v instanceof Number n) {
            out.write(n.toString());
        } else {
            out.write(DocCodec.encode(v));
        }

        if (prevVals != null && colIdx < prevVals.length) {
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

    private static String formatString(String s) {
        if (s.isEmpty()) return "\"\"";
        boolean needsQuote = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == ',' || c == '[' || c == ']' || c == '{' || c == '}' || c == '"' || c == '\\' || c == ';') {
                needsQuote = true;
                break;
            }
        }
        if (!needsQuote && (s.equals("~") || s.equals("^") || s.equals("true") || s.equals("false") || s.equals("null"))) {
            needsQuote = true;
        }
        if (needsQuote) {
            StringBuilder sb = new StringBuilder(s.length() + 8);
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"') sb.append("\\\"");
                else if (c == '\\') sb.append("\\\\");
                else if (c == '\n') sb.append("\\n");
                else if (c == '\r') sb.append("\\r");
                else if (c == '\t') sb.append("\\t");
                else sb.append(c);
            }
            sb.append('"');
            return sb.toString();
        }
        return s;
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
