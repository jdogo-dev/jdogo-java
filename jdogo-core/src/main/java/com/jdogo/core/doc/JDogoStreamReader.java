package com.jdogo.core.doc;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Reactive, chunk-by-chunk streaming reader for JDogo tabular documents.
 *
 * <p>Consumes an {@link InputStream} or {@link Reader} incrementally as tokens arrive
 * from an LLM stream (SSE) or network buffer, yielding parsed {@link Map} rows as soon
 * as newline boundaries are reached without buffering the entire document in memory.
 */
public final class JDogoStreamReader implements Iterator<Map<String, Object>>, Iterable<Map<String, Object>>, AutoCloseable {

    private final BufferedReader reader;
    private final int maxDepth;
    private final int maxCollection;
    private final long maxRows;
    private final long maxExpansion;
    private String headerLine;
    private List<DocCodec.Field> fields;
    private SchemaRowMap.RowSchema schema;
    private Map<String, Object> nextRow;
    private boolean headerParsed = false;
    private boolean closed = false;
    private long rowCount = 0;

    /** A reader with no bound on the number of rows: memory stays flat however long the stream is. */
    public JDogoStreamReader(Reader reader) {
        this(reader, 64, 100_000, Long.MAX_VALUE, DocCursor.DEFAULT_MAX_EXPANSION);
    }

    /** A reader with no bound on the number of rows: memory stays flat however long the stream is. */
    public JDogoStreamReader(InputStream in) {
        this(Utf8.reader(in), 64, 100_000, Long.MAX_VALUE, DocCursor.DEFAULT_MAX_EXPANSION);
    }

    /**
     * A reader with limits: {@code maxDepth} nesting, and {@code maxCollection} rows in the stream and items in one
     * list. Each row may copy up to 50,000,000 characters from constants, dictionaries, prefixes, suffixes and '^'.
     */
    public JDogoStreamReader(Reader reader, int maxDepth, int maxCollection) {
        this(reader, maxDepth, maxCollection, DocCursor.DEFAULT_MAX_EXPANSION);
    }

    /** As above, with the characters one row may copy (spec 2.3.2 rule 8.2: a streaming reader counts per row). */
    public JDogoStreamReader(Reader reader, int maxDepth, int maxCollection, long maxExpansion) {
        this(reader, maxDepth, maxCollection, maxCollection, maxExpansion);
    }

    private JDogoStreamReader(Reader reader, int maxDepth, int maxCollection, long maxRows, long maxExpansion) {
        this.reader = (reader instanceof BufferedReader br) ? br : new BufferedReader(reader);
        this.maxDepth = maxDepth;
        this.maxCollection = maxCollection;
        this.maxRows = maxRows;
        this.maxExpansion = maxExpansion;
    }

    private void ensureHeader() {
        if (headerParsed) return;
        try {
            String line;
            // Lines are not trimmed: spaces at either end are part of keys and values.
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first && !line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1); // byte-order mark
                first = false;
                if (!line.isBlank()) break;
            }
            if (line == null) {
                closed = true;
                headerParsed = true;
                return;
            }
            this.headerLine = line;
            if (!line.startsWith("@")) {
                throw new IllegalArgumentException("Invalid streaming JDogo header: expected '@...' but got: " + line);
            }
            if (line.startsWith("@:") || line.startsWith("@=") || line.startsWith("@{}") || line.startsWith("@[]")) {
                throw new IllegalArgumentException("Only tables ('@' headers) are streamable; decode this document with DocCodec.decode");
            }
            this.fields = DocCodec.parseHeaderSpecs(line);
            this.schema = DocCodec.schemaFor(this.fields);
            this.headerParsed = true;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read JDogo stream header", e);
        }
    }

    @Override
    public boolean hasNext() {
        if (closed) return false;
        if (nextRow != null) return true;
        ensureHeader();
        if (closed) return false;

        try {
            String line = reader.readLine();
            while (line != null && line.isEmpty()) {
                line = reader.readLine();
            }
            if (line == null) {
                closed = true;
                return false;
            }
            if (rowCount++ >= maxRows) {
                throw new DocLimitException("Maximum collection size exceeded in stream: " + maxRows);
            }
            this.nextRow = DocCodec.parseSingleRow(line, fields, schema, maxDepth, maxCollection, maxExpansion);
            return true;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read next row from JDogo stream", e);
        }
    }

    @Override
    public Map<String, Object> next() {
        if (!hasNext()) throw new NoSuchElementException("No more rows in JDogo stream");
        Map<String, Object> r = nextRow;
        nextRow = null;
        return r;
    }

    @Override
    public Iterator<Map<String, Object>> iterator() {
        return this;
    }

    public Stream<Map<String, Object>> stream() {
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(this, Spliterator.ORDERED | Spliterator.NONNULL), false);
    }

    @Override
    public void close() throws IOException {
        closed = true;
        reader.close();
    }
}
