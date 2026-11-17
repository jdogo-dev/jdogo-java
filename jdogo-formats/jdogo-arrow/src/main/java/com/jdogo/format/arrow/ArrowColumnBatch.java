package com.jdogo.format.arrow;

import java.util.*;

/**
 * In-memory columnar batch matching the VectorSchemaRoot model in Apache Arrow.
 */
public class ArrowColumnBatch {

    private final List<ArrowColumnVector> vectors;
    private final int rowCount;

    public ArrowColumnBatch(List<ArrowColumnVector> vectors) {
        Objects.requireNonNull(vectors, "vectors required");
        if (vectors.isEmpty()) {
            this.rowCount = 0;
        } else {
            this.rowCount = vectors.get(0).getLength();
            for (ArrowColumnVector v : vectors) {
                if (v.getLength() != this.rowCount) {
                    throw new IllegalArgumentException("Vector length mismatch in batch: expected " + this.rowCount + ", got " + v.getLength());
                }
            }
        }
        this.vectors = List.copyOf(vectors);
    }

    public List<ArrowColumnVector> getVectors() {
        return vectors;
    }

    public int getRowCount() {
        return rowCount;
    }

    public int getColumnCount() {
        return vectors.size();
    }

    public ArrowColumnVector getVector(int index) {
        return vectors.get(index);
    }

    public ArrowColumnVector getVector(String name) {
        for (ArrowColumnVector v : vectors) {
            if (v.getName().equals(name)) return v;
        }
        return null;
    }
}
