package com.jdogo.stream;

import com.jdogo.core.doc.JDogoColumnarBatch;

import java.io.Serializable;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/**
 * A JDogo table held by column, in primitive arrays ({@code int[]}, {@code long[]}, {@code double[]},
 * {@code boolean[]}, {@code String[]}), for handing to Arrow, DuckDB or numeric code. Read one with
 * {@link Streams#columnar(String)}. Columns and rows count from 0; the {@code get*Column} arrays are the batch's
 * own storage, so do not change them.
 */
public final class ColumnarBatch implements Serializable {

    private static final long serialVersionUID = 1L;

    private final JDogoColumnarBatch b;

    ColumnarBatch(JDogoColumnarBatch b) {
        this.b = b;
    }

    public int rowCount() {
        return b.rowCount();
    }

    public int columnCount() {
        return b.columnCount();
    }

    public String[] columnNames() {
        return b.columnNames();
    }

    public String columnName(int colIdx) {
        return b.columnName(colIdx);
    }

    public int columnIndex(String name) {
        return b.columnIndex(name);
    }

    public boolean hasColumn(String name) {
        return b.hasColumn(name);
    }

    public Class<?> columnType(int colIdx) {
        return b.columnType(colIdx);
    }

    public Class<?> columnType(String name) {
        return b.columnType(name);
    }

    public boolean isNull(int colIdx, int rowIdx) {
        return b.isNull(colIdx, rowIdx);
    }

    public boolean isNull(String name, int rowIdx) {
        return b.isNull(name, rowIdx);
    }

    public int getInt(int colIdx, int rowIdx) {
        return b.getInt(colIdx, rowIdx);
    }

    public int getInt(String name, int rowIdx) {
        return b.getInt(name, rowIdx);
    }

    public long getLong(int colIdx, int rowIdx) {
        return b.getLong(colIdx, rowIdx);
    }

    public long getLong(String name, int rowIdx) {
        return b.getLong(name, rowIdx);
    }

    public double getDouble(int colIdx, int rowIdx) {
        return b.getDouble(colIdx, rowIdx);
    }

    public double getDouble(String name, int rowIdx) {
        return b.getDouble(name, rowIdx);
    }

    public boolean getBoolean(int colIdx, int rowIdx) {
        return b.getBoolean(colIdx, rowIdx);
    }

    public boolean getBoolean(String name, int rowIdx) {
        return b.getBoolean(name, rowIdx);
    }

    public String getString(int colIdx, int rowIdx) {
        return b.getString(colIdx, rowIdx);
    }

    public String getString(String name, int rowIdx) {
        return b.getString(name, rowIdx);
    }

    public Object get(int colIdx, int rowIdx) {
        return b.get(colIdx, rowIdx);
    }

    public Object get(String name, int rowIdx) {
        return b.get(name, rowIdx);
    }

    public int[] getIntColumn(String name) {
        return b.getIntColumn(name);
    }

    public long[] getLongColumn(String name) {
        return b.getLongColumn(name);
    }

    public double[] getDoubleColumn(String name) {
        return b.getDoubleColumn(name);
    }

    public boolean[] getBooleanColumn(String name) {
        return b.getBooleanColumn(name);
    }

    public String[] getStringColumn(String name) {
        return b.getStringColumn(name);
    }

    public Object[] getObjectColumn(String name) {
        return b.getObjectColumn(name);
    }

    public BitSet getNullMask(String name) {
        return b.getNullMask(name);
    }

    public Map<String, Object> toColumnarMap() {
        return b.toColumnarMap();
    }

    public List<Map<String, Object>> toRowMaps() {
        return b.toRowMaps();
    }
}
