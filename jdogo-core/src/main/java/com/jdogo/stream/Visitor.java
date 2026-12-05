package com.jdogo.stream;

import java.util.List;

/**
 * Events from {@link Streams#parse(String, Visitor)}: a table arrives as header, row and cell events without
 * building rows in memory; any other document arrives whole through {@link #onScalarOrTree(Object)}.
 * Every method has an empty default.
 */
public interface Visitor {

    /** Parsing begins. */
    default void onDocumentStart() {}

    /** A table header, with its column names. */
    default void onHeader(List<String> columnNames) {}

    /** A table row begins (rows count from 0). */
    default void onRowStart(long rowIndex) {}

    /** One cell value of the current row. */
    default void onCell(int columnIndex, Object value) {}

    /** A table row ends. */
    default void onRowEnd(long rowIndex) {}

    /** A document that is not a table (a scalar, an object or a list), decoded whole. */
    default void onScalarOrTree(Object root) {}

    /** Parsing is done. */
    default void onDocumentEnd() {}
}
