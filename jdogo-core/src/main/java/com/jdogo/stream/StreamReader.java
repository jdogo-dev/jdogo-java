package com.jdogo.stream;

import com.jdogo.JDogo;
import com.jdogo.core.doc.JDogoStreamReader;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.Iterator;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads a JDogo table one row at a time, so memory stays flat however many rows there are.
 *
 * <pre>{@code
 * try (StreamReader rows = new StreamReader(input)) {
 *     for (Map<String, Object> row : rows) { ... }
 * }
 * }</pre>
 *
 * Only tables ({@code @} headers) stream; decode other documents with {@link JDogo#decode(String)}.
 */
public final class StreamReader implements Iterator<Map<String, Object>>, Iterable<Map<String, Object>>, AutoCloseable {

    /** Default limit on the number of rows. */
    public static final int DEFAULT_MAX_ROWS = 100_000;

    private final JDogoStreamReader in;

    /** Reads characters from {@code reader}. */
    public StreamReader(Reader reader) {
        this(reader, JDogo.MAX_DEPTH, DEFAULT_MAX_ROWS);
    }

    /** Reads UTF-8 bytes from {@code in}; a byte-order mark is skipped. */
    public StreamReader(InputStream in) {
        this.in = new JDogoStreamReader(in);
    }

    /** Reads with your own limits on nesting depth and on rows (and on items in any one list or object). */
    public StreamReader(Reader reader, int maxDepth, int maxRows) {
        this.in = new JDogoStreamReader(reader, maxDepth, maxRows);
    }

    @Override
    public boolean hasNext() {
        try {
            return in.hasNext();
        } catch (RuntimeException e) {
            throw Errors.reading(e);
        }
    }

    @Override
    public Map<String, Object> next() {
        try {
            return in.next();
        } catch (RuntimeException e) {
            throw Errors.reading(e);
        }
    }

    @Override
    public Iterator<Map<String, Object>> iterator() {
        return this;
    }

    /** The remaining rows as a sequential {@link Stream}; closing the stream does not close this reader. */
    public Stream<Map<String, Object>> stream() {
        return java.util.stream.StreamSupport.stream(
                java.util.Spliterators.spliteratorUnknownSize(this,
                        java.util.Spliterator.ORDERED | java.util.Spliterator.NONNULL), false);
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
