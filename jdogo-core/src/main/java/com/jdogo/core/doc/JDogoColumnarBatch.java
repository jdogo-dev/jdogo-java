package com.jdogo.core.doc;

import java.io.Serializable;
import java.util.*;

/**
 * Ultra-high performance, zero-copy columnar batch container for tabular JDogo documents.
 * Stores data directly in contiguous primitive arrays (int[], double[], long[], String[], boolean[])
 * with O(1) random column and cell access, ideal for Apache Arrow, Polars, DuckDB, and ML tensors.
 */
public final class JDogoColumnarBatch implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String[] names;
    private final Map<String, Integer> nameIndex;
    private final Class<?>[] types;
    private final int rowCount;

    // Type-specialized columnar storage
    private final int[][] intCols;
    private final long[][] longCols;
    private final double[][] doubleCols;
    private final boolean[][] boolCols;
    private final String[][] stringCols;
    private final Object[][] objectCols;
    private final BitSet[] nullMasks;

    public JDogoColumnarBatch(
            String[] names,
            Class<?>[] types,
            int rowCount,
            int[][] intCols,
            long[][] longCols,
            double[][] doubleCols,
            boolean[][] boolCols,
            String[][] stringCols,
            Object[][] objectCols,
            BitSet[] nullMasks
    ) {
        this.names = names.clone();
        this.types = types.clone();
        this.rowCount = rowCount;
        this.intCols = intCols;
        this.longCols = longCols;
        this.doubleCols = doubleCols;
        this.boolCols = boolCols;
        this.stringCols = stringCols;
        this.objectCols = objectCols;
        this.nullMasks = nullMasks;

        this.nameIndex = new HashMap<>(names.length * 2);
        for (int i = 0; i < names.length; i++) {
            this.nameIndex.put(names[i], i);
        }
    }

    public int rowCount() {
        return rowCount;
    }

    public int columnCount() {
        return names.length;
    }

    public String[] columnNames() {
        return names.clone();
    }

    public String columnName(int colIdx) {
        return names[colIdx];
    }

    public int columnIndex(String name) {
        Integer idx = nameIndex.get(name);
        if (idx == null) throw new IllegalArgumentException("Unknown column: " + name);
        return idx;
    }

    public boolean hasColumn(String name) {
        return nameIndex.containsKey(name);
    }

    public Class<?> columnType(int colIdx) {
        return types[colIdx];
    }

    public Class<?> columnType(String name) {
        return types[columnIndex(name)];
    }

    public boolean isNull(int colIdx, int rowIdx) {
        BitSet mask = nullMasks[colIdx];
        return mask != null && mask.get(rowIdx);
    }

    public boolean isNull(String name, int rowIdx) {
        return isNull(columnIndex(name), rowIdx);
    }

    // --- Typed Primitive Accessors ---

    public int getInt(int colIdx, int rowIdx) {
        if (intCols[colIdx] == null) {
            Object v = get(colIdx, rowIdx);
            return v instanceof Number n ? n.intValue() : 0;
        }
        return intCols[colIdx][rowIdx];
    }

    public int getInt(String name, int rowIdx) {
        return getInt(columnIndex(name), rowIdx);
    }

    public long getLong(int colIdx, int rowIdx) {
        if (longCols[colIdx] == null) {
            if (intCols[colIdx] != null) return intCols[colIdx][rowIdx];
            Object v = get(colIdx, rowIdx);
            return v instanceof Number n ? n.longValue() : 0L;
        }
        return longCols[colIdx][rowIdx];
    }

    public long getLong(String name, int rowIdx) {
        return getLong(columnIndex(name), rowIdx);
    }

    public double getDouble(int colIdx, int rowIdx) {
        if (doubleCols[colIdx] == null) {
            if (intCols[colIdx] != null) return intCols[colIdx][rowIdx];
            if (longCols[colIdx] != null) return longCols[colIdx][rowIdx];
            Object v = get(colIdx, rowIdx);
            return v instanceof Number n ? n.doubleValue() : 0.0;
        }
        return doubleCols[colIdx][rowIdx];
    }

    public double getDouble(String name, int rowIdx) {
        return getDouble(columnIndex(name), rowIdx);
    }

    public boolean getBoolean(int colIdx, int rowIdx) {
        if (boolCols[colIdx] == null) {
            Object v = get(colIdx, rowIdx);
            return Boolean.TRUE.equals(v);
        }
        return boolCols[colIdx][rowIdx];
    }

    public boolean getBoolean(String name, int rowIdx) {
        return getBoolean(columnIndex(name), rowIdx);
    }

    public String getString(int colIdx, int rowIdx) {
        if (stringCols[colIdx] == null) {
            Object v = get(colIdx, rowIdx);
            return v != null ? v.toString() : null;
        }
        return stringCols[colIdx][rowIdx];
    }

    public String getString(String name, int rowIdx) {
        return getString(columnIndex(name), rowIdx);
    }

    public Object get(int colIdx, int rowIdx) {
        if (isNull(colIdx, rowIdx)) return null;
        if (intCols[colIdx] != null) return intCols[colIdx][rowIdx];
        if (longCols[colIdx] != null) return longCols[colIdx][rowIdx];
        if (doubleCols[colIdx] != null) return doubleCols[colIdx][rowIdx];
        if (boolCols[colIdx] != null) return boolCols[colIdx][rowIdx];
        if (stringCols[colIdx] != null) return stringCols[colIdx][rowIdx];
        if (objectCols[colIdx] != null) return objectCols[colIdx][rowIdx];
        return null;
    }

    public Object get(String name, int rowIdx) {
        return get(columnIndex(name), rowIdx);
    }

    // --- Direct Column Vectors (Zero-Copy) ---

    public int[] getIntColumn(String name) {
        return intCols[columnIndex(name)];
    }

    public long[] getLongColumn(String name) {
        return longCols[columnIndex(name)];
    }

    public double[] getDoubleColumn(String name) {
        return doubleCols[columnIndex(name)];
    }

    public boolean[] getBooleanColumn(String name) {
        return boolCols[columnIndex(name)];
    }

    public String[] getStringColumn(String name) {
        return stringCols[columnIndex(name)];
    }

    public Object[] getObjectColumn(String name) {
        return objectCols[columnIndex(name)];
    }

    public BitSet getNullMask(String name) {
        return nullMasks[columnIndex(name)];
    }

    /**
     * Returns a columnar map representation suitable for immediate ingestion
     * into Apache Arrow, Pandas, Polars, or DuckDB.
     */
    public Map<String, Object> toColumnarMap() {
        Map<String, Object> map = new LinkedHashMap<>(names.length);
        for (int i = 0; i < names.length; i++) {
            String name = names[i];
            if (intCols[i] != null) map.put(name, intCols[i]);
            else if (longCols[i] != null) map.put(name, longCols[i]);
            else if (doubleCols[i] != null) map.put(name, doubleCols[i]);
            else if (boolCols[i] != null) map.put(name, boolCols[i]);
            else if (stringCols[i] != null) map.put(name, stringCols[i]);
            else map.put(name, objectCols[i]);
        }
        return map;
    }

    /**
     * Converts the columnar batch into standard row maps with full lossless fidelity.
     */
    public List<Map<String, Object>> toRowMaps() {
        List<Map<String, Object>> rows = new ArrayList<>(rowCount);
        SchemaRowMap.RowSchema schema = new SchemaRowMap.RowSchema(names);
        for (int r = 0; r < rowCount; r++) {
            Object[] values = new Object[names.length];
            long mask = 0L;
            for (int c = 0; c < names.length; c++) {
                if (!isNull(c, r)) {
                    values[c] = get(c, r);
                    mask |= (1L << c);
                }
            }
            rows.add(new SchemaRowMap(schema, values, mask));
        }
        return rows;
    }
}
