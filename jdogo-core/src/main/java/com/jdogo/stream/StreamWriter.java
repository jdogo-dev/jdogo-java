package com.jdogo.stream;

import com.jdogo.core.doc.JDogoStreamWriter;

import java.io.Flushable;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.util.List;
import java.util.Map;

/**
 * Writes a JDogo table one row at a time. Write the header once, then any number of rows; the text is the same
 * as {@link com.jdogo.JDogo#encode(Object)} writes for the whole list.
 *
 * <pre>{@code
 * try (StreamWriter out = new StreamWriter(writer)) {
 *     out.writeHeader("id", "name");
 *     out.writeRow(1, "Ada");
 *     out.writeRow(Map.of("id", 2, "name", "Linus"));
 * }
 * }</pre>
 */
public final class StreamWriter implements AutoCloseable, Flushable {

    private final JDogoStreamWriter out;

    /** Writes characters to {@code out}. */
    public StreamWriter(Writer out) {
        this.out = new JDogoStreamWriter(out);
    }

    /** Writes characters to {@code out}, flushing after every row when {@code autoFlush} is true. */
    public StreamWriter(Writer out, boolean autoFlush) {
        this.out = new JDogoStreamWriter(out, autoFlush);
    }

    /** Writes UTF-8 bytes to {@code out}. */
    public StreamWriter(OutputStream out) {
        this.out = new JDogoStreamWriter(out);
    }

    /** Writes UTF-8 bytes to {@code out}, flushing after every row when {@code autoFlush} is true. */
    public StreamWriter(OutputStream out, boolean autoFlush) {
        this.out = new JDogoStreamWriter(out, autoFlush);
    }

    /** Writes the header: the column names, unique and at least one. */
    public StreamWriter writeHeader(String... names) throws IOException {
        out.writeHeader(names);
        return this;
    }

    /** Writes the header: the column names, unique and at least one. */
    public StreamWriter writeHeader(List<String> names) throws IOException {
        out.writeHeader(names);
        return this;
    }

    /** Writes one row by column name; a missing key is written as missing, a key that is not a column is refused. */
    public StreamWriter writeRow(Map<String, ?> row) throws IOException {
        out.writeRow(row);
        return this;
    }

    /** Writes one row, one value per column in header order. */
    public StreamWriter writeRow(Object... values) throws IOException {
        out.writeRow(values);
        return this;
    }

    /** The number of rows written so far. */
    public long rowCount() {
        return out.getRowCount();
    }

    @Override
    public void flush() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
