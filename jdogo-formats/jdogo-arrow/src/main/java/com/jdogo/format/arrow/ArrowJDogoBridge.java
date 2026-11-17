package com.jdogo.format.arrow;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Zero-copy high-throughput streaming bridge between columnar vector batches
 * and JDogo tabular representation without allocating intermediate POJOs or maps.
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

        // 1. Write Header: @col1,col2,col3...
        writer.write("@");
        for (int c = 0; c < colCount; c++) {
            if (c > 0) writer.write(",");
            writer.write(escapeHeader(batch.getVector(c).getName()));
        }
        writer.write("\n");

        // 2. Stream Rows directly from column vector buffers
        for (int r = 0; r < rowCount; r++) {
            for (int c = 0; c < colCount; c++) {
                if (c > 0) writer.write("|");
                ArrowColumnVector v = batch.getVector(c);
                if (!v.isNull(r)) {
                    writer.write(escapeCell(v.getString(r)));
                }
            }
            writer.write("\n");
        }
        writer.flush();
    }

    /**
     * Deserializes a JDogo tabular compact stream directly into typed column vectors.
     */
    public static ArrowColumnBatch importFromJDogo(Reader reader, List<Class<?>> targetTypes) throws IOException {
        Objects.requireNonNull(reader, "reader required");
        Objects.requireNonNull(targetTypes, "targetTypes required");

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

    private static String escapeHeader(String name) {
        return name.replace(",", "\\,");
    }

    private static String escapeCell(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unescapeCell(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("\\|", "|").replace("\\n", "\n").replace("\\r", "\r").replace("\\\\", "\\");
    }
}
