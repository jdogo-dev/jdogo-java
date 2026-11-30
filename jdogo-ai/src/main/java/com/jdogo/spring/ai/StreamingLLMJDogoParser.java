package com.jdogo.spring.ai;

import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.doc.JDogoVisitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Real-time streaming decoder for LLM token streams (OpenAI, Anthropic, Spring AI).
 * Buffers partial token chunks as they arrive over SSE (Server-Sent Events) and
 * incrementally dispatches parsed records to a JDogoVisitor in O(1) memory.
 */
public class StreamingLLMJDogoParser {

    private final JDogoVisitor visitor;
    private final StringBuilder buffer = new StringBuilder(1024);
    private boolean headerSeen = false;
    private List<String> headerCols = null;
    private long rowIndex = 0;

    public StreamingLLMJDogoParser(JDogoVisitor visitor) {
        if (visitor == null) throw new IllegalArgumentException("visitor must not be null");
        this.visitor = visitor;
        this.visitor.onDocumentStart();
    }

    /**
     * Ingests an incoming token chunk from an LLM stream.
     */
    public synchronized void feed(String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        buffer.append(chunk);

        int lineEnd;
        while ((lineEnd = buffer.indexOf("\n")) >= 0) {
            String line = buffer.substring(0, lineEnd).trim();
            buffer.delete(0, lineEnd + 1);

            if (line.isEmpty()) continue;

            if (!headerSeen && line.startsWith("@")) {
                headerSeen = true;
                headerCols = new ArrayList<>();
                String spec = line.substring(1);
                for (String col : spec.split(",")) {
                    // strip modifiers for field names
                    int modIdx = col.indexOf('+');
                    if (modIdx < 0) modIdx = col.indexOf('=');
                    if (modIdx < 0) modIdx = col.indexOf('?');
                    if (modIdx < 0) modIdx = col.indexOf('{');
                    String name = modIdx >= 0 ? col.substring(0, modIdx) : col;
                    headerCols.add(name.trim());
                }
                visitor.onHeader(headerCols);
            } else if (headerSeen) {
                // Parse row
                visitor.onRowStart(rowIndex);
                String docFragment = "@" + String.join(",", headerCols) + "\n" + line;
                try {
                    Object parsed = DocCodec.decode(docFragment);
                    if (parsed instanceof List<?> list && !list.isEmpty()) {
                        Object first = list.get(0);
                        if (first instanceof Map<?, ?> rowMap) {
                            int c = 0;
                            for (String col : headerCols) {
                                visitor.onCell(c++, rowMap.get(col));
                            }
                        }
                    }
                } catch (Exception ignored) {}
                visitor.onRowEnd(rowIndex++);
            }
        }
    }

    /**
     * Finalizes the stream when the LLM finishes generating tokens.
     */
    public synchronized void finish() {
        if (buffer.length() > 0) {
            feed("\n");
        }
        visitor.onDocumentEnd();
    }
}
