package com.jdogo.format.arrow;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Moves column batches ({@link ArrowColumnBatch}: int, long, double, boolean and string vectors with null
 * masks) to and from JDogo table documents. Copy your Apache Arrow vectors into these, or build them from
 * any columnar source; the text is the same 2.x document every SDK reads. Nulls stay nulls.
 * Reading also accepts the 1.x pipe-delimited form.
 */
public final class ArrowJDogoBridge {

    private ArrowJDogoBridge() {}

    /**
     * Serializes an ArrowColumnBatch directly to a Writer in JDogo tabular compact format.
     */
    public static void exportToJDogo(ArrowColumnBatch batch, Writer writer) throws IOException {
        Objects.requireNonNull(batch, "batch required");
        Objects.requireNonNull(writer, "writer required");

        int colCount = batch.getColumnCount();
        int rowCount = batch.getRowCount();
        List<Map<String, Object>> rows = new ArrayList<>(rowCount);
        for (int r = 0; r < rowCount; r++) {
            Map<String, Object> row = new LinkedHashMap<>(colCount * 2);
            for (int c = 0; c < colCount; c++) {
                ArrowColumnVector v = batch.getVector(c);
                row.put(v.getName(), cellValue(v, r));
            }
            rows.add(row);
        }
        writer.write(com.jdogo.core.doc.DocCodec.encode(rows));
        writer.flush();
    }

    private static Object cellValue(ArrowColumnVector v, int r) {
        if (v.isNull(r)) return null;
        if (v instanceof ArrowColumnVector.IntVector iv) return iv.get(r);
        if (v instanceof ArrowColumnVector.LongVector lv) return lv.get(r);
        if (v instanceof ArrowColumnVector.DoubleVector dv) return dv.get(r);
        if (v instanceof ArrowColumnVector.BooleanVector bv) return bv.get(r);
        if (v instanceof ArrowColumnVector.StringVector sv) return sv.get(r);
        return v.getString(r);
    }

    public static ArrowColumnBatch importFromJDogo(Reader reader, List<Class<?>> targetTypes) throws IOException {
        Objects.requireNonNull(reader, "reader required");
        Objects.requireNonNull(targetTypes, "targetTypes required");

        StringBuilder all = new StringBuilder();
        char[] buf = new char[8192];
        for (int n; (n = reader.read(buf)) > 0; ) all.append(buf, 0, n);
        String text = all.toString();
        Object tree;
        try {
            tree = com.jdogo.core.doc.DocCodec.decode(text);
        } catch (IllegalArgumentException e) {
            return importLegacy(new StringReader(text), targetTypes); // 1.x pipe-delimited text
        }
        if (!(tree instanceof List<?> list)) {
            throw new IllegalArgumentException("Expected a JDogo table (a list of objects)");
        }
        List<String> names = new ArrayList<>();
        for (Object row : list) {
            if (!(row instanceof Map<?, ?> m)) throw new IllegalArgumentException("Expected a JDogo table (a list of objects)");
            for (Object k : m.keySet()) if (!names.contains(String.valueOf(k))) names.add(String.valueOf(k));
        }
        if (names.size() != targetTypes.size()) {
            throw new IllegalArgumentException(String.format("Column count mismatch: the table has %d columns, but %d types provided",
                    names.size(), targetTypes.size()));
        }
        int rows = list.size();
        List<ArrowColumnVector> vectors = new ArrayList<>(names.size());
        for (int c = 0; c < names.size(); c++) {
            String name = names.get(c);
            Class<?> type = targetTypes.get(c);
            boolean[] nulls = new boolean[rows];
            Object[] vals = new Object[rows];
            for (int r = 0; r < rows; r++) {
                vals[r] = ((Map<?, ?>) list.get(r)).get(name);
                nulls[r] = vals[r] == null;
            }
            if (type == Integer.class || type == int.class) {
                int[] data = new int[rows];
                for (int r = 0; r < rows; r++) if (!nulls[r]) data[r] = number(vals[r], name).intValue();
                vectors.add(new ArrowColumnVector.IntVector(name, data, nulls));
            } else if (type == Long.class || type == long.class) {
                long[] data = new long[rows];
                for (int r = 0; r < rows; r++) if (!nulls[r]) data[r] = number(vals[r], name).longValue();
                vectors.add(new ArrowColumnVector.LongVector(name, data, nulls));
            } else if (type == Double.class || type == double.class) {
                double[] data = new double[rows];
                for (int r = 0; r < rows; r++) if (!nulls[r]) data[r] = number(vals[r], name).doubleValue();
                vectors.add(new ArrowColumnVector.DoubleVector(name, data, nulls));
            } else if (type == Boolean.class || type == boolean.class) {
                boolean[] data = new boolean[rows];
                for (int r = 0; r < rows; r++) {
                    if (nulls[r]) continue;
                    if (!(vals[r] instanceof Boolean b)) throw new IllegalArgumentException("Column " + name + ": expected true or false, found " + vals[r]);
                    data[r] = b;
                }
                vectors.add(new ArrowColumnVector.BooleanVector(name, data, nulls));
            } else {
                String[] data = new String[rows];
                for (int r = 0; r < rows; r++) data[r] = nulls[r] ? null : String.valueOf(vals[r]);
                vectors.add(new ArrowColumnVector.StringVector(name, data));
            }
        }
        return new ArrowColumnBatch(vectors);
    }

    private static Number number(Object v, String column) {
        if (v instanceof Number n) return n;
        throw new IllegalArgumentException("Column " + column + ": expected a number, found " + v);
    }

    private static ArrowColumnBatch importLegacy(Reader reader, List<Class<?>> targetTypes) throws IOException {
        BufferedReader br = (reader instanceof BufferedReader b) ? b : new BufferedReader(reader);
        String headerLine = br.readLine();
        if (headerLine == null || !headerLine.startsWith("@")) {
            throw new IllegalArgumentException("Invalid JDogo tabular stream: missing '@' header line");
        }

        String[] colNames = headerLine.substring(1).split(",");
        int colCount = colNames.length;
        if (colCount != targetTypes.size()) {
            throw new IllegalArgumentException(String.format("Column count mismatch: header has %d cols, but %d types provided",
                    colCount, targetTypes.size()));
        }

        List<List<String>> stringColumns = new ArrayList<>(colCount);
        for (int i = 0; i < colCount; i++) {
            stringColumns.add(new ArrayList<>());
        }

        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;

            String[] cells = line.split("\\|", -1);
            for (int c = 0; c < colCount; c++) {
                String val = c < cells.length ? unescapeCell(cells[c]) : "";
                stringColumns.get(c).add(val);
            }
        }

        int rows = stringColumns.get(0).size();
        List<ArrowColumnVector> vectors = new ArrayList<>(colCount);

        for (int c = 0; c < colCount; c++) {
            String name = colNames[c].trim();
            Class<?> type = targetTypes.get(c);
            List<String> rawVals = stringColumns.get(c);

            if (type == Integer.class || type == int.class) {
                int[] data = new int[rows];
                boolean[] nulls = new boolean[rows];
                for (int r = 0; r < rows; r++) {
                    String s = rawVals.get(r);
                    if (s.isEmpty()) {
                        nulls[r] = true;
                    } else {
                        data[r] = Integer.parseInt(s);
                    }
                }
                vectors.add(new ArrowColumnVector.IntVector(name, data, nulls));
            } else if (type == Long.class || type == long.class) {
                long[] data = new long[rows];
                boolean[] nulls = new boolean[rows];
                for (int r = 0; r < rows; r++) {
                    String s = rawVals.get(r);
                    if (s.isEmpty()) {
                        nulls[r] = true;
                    } else {
                        data[r] = Long.parseLong(s);
                    }
                }
                vectors.add(new ArrowColumnVector.LongVector(name, data, nulls));
            } else if (type == Double.class || type == double.class) {
                double[] data = new double[rows];
                boolean[] nulls = new boolean[rows];
                for (int r = 0; r < rows; r++) {
                    String s = rawVals.get(r);
                    if (s.isEmpty()) {
                        nulls[r] = true;
                    } else {
                        data[r] = Double.parseDouble(s);
                    }
                }
                vectors.add(new ArrowColumnVector.DoubleVector(name, data, nulls));
            } else if (type == Boolean.class || type == boolean.class) {
                boolean[] data = new boolean[rows];
                boolean[] nulls = new boolean[rows];
                for (int r = 0; r < rows; r++) {
                    String s = rawVals.get(r);
                    if (s.isEmpty()) {
                        nulls[r] = true;
                    } else {
                        data[r] = Boolean.parseBoolean(s);
                    }
                }
                vectors.add(new ArrowColumnVector.BooleanVector(name, data, nulls));
            } else {
                String[] data = new String[rows];
                for (int r = 0; r < rows; r++) {
                    String s = rawVals.get(r);
                    data[r] = s.isEmpty() ? null : s;
                }
                vectors.add(new ArrowColumnVector.StringVector(name, data));
            }
        }

        return new ArrowColumnBatch(vectors);
    }

    private static String unescapeCell(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("\\|", "|").replace("\\n", "\n").replace("\\r", "\r").replace("\\\\", "\\");
    }
}
