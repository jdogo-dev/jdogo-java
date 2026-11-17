package com.jdogo.core.doc;

import java.util.List;

/**
 * Event-driven Visitor interface for zero-allocation streaming processing of JDogo documents.
 * Allows consumers to process massive datasets in O(1) memory without materializing
 * an in-memory {@code List<Map<String, Object>>} object graph.
 */
public interface JDogoVisitor {

    /** Invoked when document parsing begins. */
    default void onDocumentStart() {}

    /** Invoked when a tabular schema header is encountered. */
    default void onHeader(List<String> columnNames) {}

    /** Invoked at the start of each row in a tabular dataset. */
    default void onRowStart(long rowIndex) {}

    /** Invoked for each parsed cell value in a row. */
    default void onCell(int columnIndex, Object value) {}

    /** Invoked at the end of each row in a tabular dataset. */
    default void onRowEnd(long rowIndex) {}

    /** Invoked for a non-tabular root value (e.g. primitive, standalone object or array). */
    default void onScalarOrTree(Object root) {}

    /** Invoked when document parsing completes. */
    default void onDocumentEnd() {}
}
