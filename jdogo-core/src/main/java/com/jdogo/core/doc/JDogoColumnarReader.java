package com.jdogo.core.doc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Ultra-fast reader that deserializes JDogo tabular documents directly into {@link JDogoColumnarBatch}.
 * Bypasses row-by-row Map allocations and populates typed columnar vectors directly.
 */
public final class JDogoColumnarReader implements JDogoVisitor {

    private String[] names;
    private int columnCount;
    private int capacity;
    private int rowCount;
    private int currentRow;

    private Class<?>[] types;
    private int[][] intCols;
    private long[][] longCols;
    private double[][] doubleCols;
    private boolean[][] boolCols;
    private String[][] stringCols;
    private Object[][] objectCols;
    private BitSet[] nullMasks;

    public JDogoColumnarReader() {
        this(1024);
    }

    public JDogoColumnarReader(int initialCapacity) {
        this.capacity = Math.max(16, initialCapacity);
    }

    public static JDogoColumnarBatch read(String text) {
        return read(text, 1024);
    }

    public static JDogoColumnarBatch read(String text, int capacityHint) {
        JDogoColumnarReader reader = new JDogoColumnarReader(capacityHint);
        DocCodec.parse(text, reader);
        return reader.toBatch();
    }

    public static JDogoColumnarBatch read(InputStream in) throws IOException {
        return read(in, 1024);
    }

    public static JDogoColumnarBatch read(InputStream in, int capacityHint) throws IOException {
        JDogoColumnarReader reader = new JDogoColumnarReader(capacityHint);
        ByteDocCodec.parse(in, reader);
        return reader.toBatch();
    }

    // --- JDogoVisitor Lifecycle ---

    @Override
    public void onDocumentStart() {
        this.rowCount = 0;
        this.currentRow = 0;
    }

    @Override
    public void onHeader(List<String> headerNames) {
        this.columnCount = headerNames.size();
        this.names = headerNames.toArray(new String[columnCount]);
        this.types = new Class<?>[columnCount];

        this.intCols = new int[columnCount][];
        this.longCols = new long[columnCount][];
        this.doubleCols = new double[columnCount][];
        this.boolCols = new boolean[columnCount][];
        this.stringCols = new String[columnCount][];
        this.objectCols = new Object[columnCount][];
        this.nullMasks = new BitSet[columnCount];

        for (int i = 0; i < columnCount; i++) {
            this.nullMasks[i] = new BitSet(capacity);
        }
    }

    @Override
    public void onRowStart(long rowIdx) {
        this.currentRow = (int) rowIdx;
        if (currentRow >= capacity) {
            grow();
        }
    }

    @Override
    public void onCell(int colIdx, Object value) {
        if (colIdx >= columnCount) return;

        if (value == null) {
            nullMasks[colIdx].set(currentRow);
            return;
        }

        Class<?> currentType = types[colIdx];

        if (currentType == null) {
            // First non-null value determines initial column type
            initializeColumn(colIdx, value);
            return;
        }

        if (currentType == Integer.class) {
            if (value instanceof Integer i) {
                intCols[colIdx][currentRow] = i;
            } else if (value instanceof Long l) {
                promoteIntToLong(colIdx);
                longCols[colIdx][currentRow] = l;
            } else if (value instanceof Number n) {
                promoteToDouble(colIdx);
                doubleCols[colIdx][currentRow] = n.doubleValue();
            } else {
                promoteToObject(colIdx);
                objectCols[colIdx][currentRow] = value;
            }
        } else if (currentType == Long.class) {
            if (value instanceof Number n) {
                if (value instanceof Double || value instanceof Float) {
                    promoteToDouble(colIdx);
                    doubleCols[colIdx][currentRow] = n.doubleValue();
                } else {
                    longCols[colIdx][currentRow] = n.longValue();
                }
            } else {
                promoteToObject(colIdx);
                objectCols[colIdx][currentRow] = value;
            }
        } else if (currentType == Double.class) {
            if (value instanceof Number n) {
                doubleCols[colIdx][currentRow] = n.doubleValue();
            } else {
                promoteToObject(colIdx);
                objectCols[colIdx][currentRow] = value;
            }
        } else if (currentType == Boolean.class) {
            if (value instanceof Boolean b) {
                boolCols[colIdx][currentRow] = b;
            } else {
                promoteToObject(colIdx);
                objectCols[colIdx][currentRow] = value;
            }
        } else if (currentType == String.class) {
            if (value instanceof String s) {
                stringCols[colIdx][currentRow] = s;
            } else {
                promoteToObject(colIdx);
                objectCols[colIdx][currentRow] = value;
            }
        } else {
            objectCols[colIdx][currentRow] = value;
        }
    }

    @Override
    public void onRowEnd(long rowIdx) {
        rowCount = (int) (rowIdx + 1);
    }

    @Override
    public void onDocumentEnd() {
        // Trim columns to exact rowCount
        trimToSize();
    }

    @Override
    public void onScalarOrTree(Object value) {
        // Non-tabular fallback
        if (value instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?>) {
            // Already handled via parse()
        }
    }

    // --- Column Initialization & Promotion ---

    private void initializeColumn(int colIdx, Object value) {
        if (value instanceof Integer i) {
            types[colIdx] = Integer.class;
            intCols[colIdx] = new int[capacity];
            intCols[colIdx][currentRow] = i;
        } else if (value instanceof Long l) {
            types[colIdx] = Long.class;
            longCols[colIdx] = new long[capacity];
            longCols[colIdx][currentRow] = l;
        } else if (value instanceof Number n) {
            types[colIdx] = Double.class;
            doubleCols[colIdx] = new double[capacity];
            doubleCols[colIdx][currentRow] = n.doubleValue();
        } else if (value instanceof Boolean b) {
            types[colIdx] = Boolean.class;
            boolCols[colIdx] = new boolean[capacity];
            boolCols[colIdx][currentRow] = b;
        } else if (value instanceof String s) {
            types[colIdx] = String.class;
            stringCols[colIdx] = new String[capacity];
            stringCols[colIdx][currentRow] = s;
        } else {
            types[colIdx] = Object.class;
            objectCols[colIdx] = new Object[capacity];
            objectCols[colIdx][currentRow] = value;
        }
    }

    private void promoteIntToLong(int colIdx) {
        types[colIdx] = Long.class;
        long[] newCol = new long[capacity];
        int[] oldCol = intCols[colIdx];
        if (oldCol != null) {
            for (int i = 0; i < currentRow; i++) {
                if (!nullMasks[colIdx].get(i)) newCol[i] = oldCol[i];
            }
        }
        longCols[colIdx] = newCol;
        intCols[colIdx] = null;
    }

    private void promoteToDouble(int colIdx) {
        types[colIdx] = Double.class;
        double[] newCol = new double[capacity];
        if (intCols[colIdx] != null) {
            int[] oldCol = intCols[colIdx];
            for (int i = 0; i < currentRow; i++) {
                if (!nullMasks[colIdx].get(i)) newCol[i] = oldCol[i];
            }
            intCols[colIdx] = null;
        } else if (longCols[colIdx] != null) {
            long[] oldCol = longCols[colIdx];
            for (int i = 0; i < currentRow; i++) {
                if (!nullMasks[colIdx].get(i)) newCol[i] = oldCol[i];
            }
            longCols[colIdx] = null;
        }
        doubleCols[colIdx] = newCol;
    }

    private void promoteToObject(int colIdx) {
        types[colIdx] = Object.class;
        Object[] newCol = new Object[capacity];
        for (int i = 0; i < currentRow; i++) {
            if (!nullMasks[colIdx].get(i)) {
                if (intCols[colIdx] != null) newCol[i] = intCols[colIdx][i];
                else if (longCols[colIdx] != null) newCol[i] = longCols[colIdx][i];
                else if (doubleCols[colIdx] != null) newCol[i] = doubleCols[colIdx][i];
                else if (boolCols[colIdx] != null) newCol[i] = boolCols[colIdx][i];
                else if (stringCols[colIdx] != null) newCol[i] = stringCols[colIdx][i];
            }
        }
        objectCols[colIdx] = newCol;
        intCols[colIdx] = null;
        longCols[colIdx] = null;
        doubleCols[colIdx] = null;
        boolCols[colIdx] = null;
        stringCols[colIdx] = null;
    }

    private void grow() {
        int newCap = capacity * 2;
        for (int i = 0; i < columnCount; i++) {
            if (intCols[i] != null) intCols[i] = Arrays.copyOf(intCols[i], newCap);
            if (longCols[i] != null) longCols[i] = Arrays.copyOf(longCols[i], newCap);
            if (doubleCols[i] != null) doubleCols[i] = Arrays.copyOf(doubleCols[i], newCap);
            if (boolCols[i] != null) boolCols[i] = Arrays.copyOf(boolCols[i], newCap);
            if (stringCols[i] != null) stringCols[i] = Arrays.copyOf(stringCols[i], newCap);
            if (objectCols[i] != null) objectCols[i] = Arrays.copyOf(objectCols[i], newCap);
        }
        capacity = newCap;
    }

    private void trimToSize() {
        if (names == null) {
            names = new String[0];
            types = new Class<?>[0];
            return;
        }
        for (int i = 0; i < columnCount; i++) {
            if (types[i] == null) {
                types[i] = Object.class;
                objectCols[i] = new Object[rowCount];
            } else if (intCols[i] != null && intCols[i].length != rowCount) {
                intCols[i] = Arrays.copyOf(intCols[i], rowCount);
            } else if (longCols[i] != null && longCols[i].length != rowCount) {
                longCols[i] = Arrays.copyOf(longCols[i], rowCount);
            } else if (doubleCols[i] != null && doubleCols[i].length != rowCount) {
                doubleCols[i] = Arrays.copyOf(doubleCols[i], rowCount);
            } else if (boolCols[i] != null && boolCols[i].length != rowCount) {
                boolCols[i] = Arrays.copyOf(boolCols[i], rowCount);
            } else if (stringCols[i] != null && stringCols[i].length != rowCount) {
                stringCols[i] = Arrays.copyOf(stringCols[i], rowCount);
            } else if (objectCols[i] != null && objectCols[i].length != rowCount) {
                objectCols[i] = Arrays.copyOf(objectCols[i], rowCount);
            }
        }
    }

    public JDogoColumnarBatch toBatch() {
        trimToSize();
        return new JDogoColumnarBatch(
                names,
                types,
                rowCount,
                intCols,
                longCols,
                doubleCols,
                boolCols,
                stringCols,
                objectCols,
                nullMasks
        );
    }
}
