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
    private String headerLine;
    private List<DocCodec.Field> fields;
    private SchemaRowMap.RowSchema schema;
    private Map<String, Object> nextRow;
    private boolean headerParsed = false;
    private boolean closed = false;
    private long rowCount = 0;

    public JDogoStreamReader(Reader reader) {
        this(reader, 64, 100_000);
    }

    public JDogoStreamReader(InputStream in) {
        this(Utf8.reader(in), 64, 100_000);
    }

    public JDogoStreamReader(Reader reader, int maxDepth, int maxCollection) {
        this.reader = (reader instanceof BufferedReader br) ? br : new BufferedReader(reader);
        this.maxDepth = maxDepth;
        this.maxCollection = maxCollection;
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
            if (rowCount++ >= maxCollection) {
                throw new IllegalArgumentException("Maximum collection size exceeded in stream: " + maxCollection);
            }
            this.nextRow = DocCodec.parseSingleRow(line, fields, schema, maxDepth, maxCollection);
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
