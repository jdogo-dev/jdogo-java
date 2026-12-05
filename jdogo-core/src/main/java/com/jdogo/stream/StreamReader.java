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

    /**
     * The limit on items in any one list or object of a row. Since 3.0.1 the constructors without limits read any
     * number of rows (before, they also stopped at this many rows); pass it to {@link #StreamReader(Reader, int, int)}
     * to bound the rows too.
     */
    public static final int DEFAULT_MAX_ROWS = 100_000;

    private final JDogoStreamReader in;

    /** Reads characters from {@code reader}, any number of rows. */
    public StreamReader(Reader reader) {
        this.in = new JDogoStreamReader(reader);
    }

    /** Reads UTF-8 bytes from {@code in}, any number of rows; a byte-order mark is skipped. */
    public StreamReader(InputStream in) {
        this.in = new JDogoStreamReader(in);
    }

    /** Reads with your own limits on nesting depth and on rows (and on items in any one list or object). */
    public StreamReader(Reader reader, int maxDepth, int maxRows) {
        this.in = new JDogoStreamReader(reader, maxDepth, maxRows);
    }

    /**
     * As above, with the characters one row may copy from column constants, dictionaries, prefixes, suffixes and
     * {@code ^} cells (spec 2.3.2 section 8; default 50,000,000).
     */
    public StreamReader(Reader reader, int maxDepth, int maxRows, long maxExpansion) {
        this.in = new JDogoStreamReader(reader, maxDepth, maxRows, maxExpansion);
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
