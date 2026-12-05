package com.jdogo.stream;

import com.jdogo.core.doc.ByteDocCodec;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.doc.JDogoColumnarReader;
import com.jdogo.core.doc.JDogoVisitor;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;

/** Event parsing and columnar reading of JDogo text. Row-by-row reading is {@link StreamReader}. */
public final class Streams {

    private Streams() {}

    /** Parses {@code text}, calling {@code visitor} for each event. */
    public static void parse(String text, Visitor visitor) {
        Objects.requireNonNull(visitor, "visitor");
        try {
            DocCodec.parse(text, adapt(visitor));
        } catch (RuntimeException e) {
            throw Errors.reading(e);
        }
    }

    /** Parses UTF-8 bytes from {@code in}, calling {@code visitor} for each event. */
    public static void parse(InputStream in, Visitor visitor) throws IOException {
        Objects.requireNonNull(visitor, "visitor");
        try {
            ByteDocCodec.parse(in, adapt(visitor));
        } catch (RuntimeException e) {
            throw Errors.reading(e);
        }
    }

    /** Reads a JDogo table into columns. */
    public static ColumnarBatch columnar(String text) {
        try {
            return new ColumnarBatch(JDogoColumnarReader.read(text));
        } catch (RuntimeException e) {
            throw Errors.reading(e);
        }
    }

    /** Reads a JDogo table from UTF-8 bytes into columns. */
    public static ColumnarBatch columnar(InputStream in) throws IOException {
        try {
            return new ColumnarBatch(JDogoColumnarReader.read(in));
        } catch (RuntimeException e) {
            throw Errors.reading(e);
        }
    }

    private static JDogoVisitor adapt(Visitor v) {
        return new JDogoVisitor() {
            @Override public void onDocumentStart() { v.onDocumentStart(); }
            @Override public void onHeader(List<String> columnNames) { v.onHeader(columnNames); }
            @Override public void onRowStart(long rowIndex) { v.onRowStart(rowIndex); }
            @Override public void onCell(int columnIndex, Object value) { v.onCell(columnIndex, value); }
            @Override public void onRowEnd(long rowIndex) { v.onRowEnd(rowIndex); }
            @Override public void onScalarOrTree(Object root) { v.onScalarOrTree(root); }
            @Override public void onDocumentEnd() { v.onDocumentEnd(); }
        };
    }
}
