package com.jdogo.format.arrow;

public interface ArrowColumnVector {
    String getName();
    int getLength();
    String getString(int row);
    boolean isNull(int row);

    class IntVector implements ArrowColumnVector {
        private final String name;
        private final int[] data;
        private final boolean[] nulls;

        public IntVector(String name, int[] data, boolean[] nulls) {
            this.name = name;
            this.data = data;
            this.nulls = nulls;
        }

        @Override public String getName() { return name; }
        @Override public int getLength() { return data.length; }
        @Override public boolean isNull(int row) { return nulls != null && nulls[row]; }
        @Override public String getString(int row) { return isNull(row) ? "" : String.valueOf(data[row]); }
        public int get(int row) { return data[row]; }
    }

    class LongVector implements ArrowColumnVector {
        private final String name;
        private final long[] data;
        private final boolean[] nulls;

        public LongVector(String name, long[] data, boolean[] nulls) {
            this.name = name;
            this.data = data;
            this.nulls = nulls;
        }

        @Override public String getName() { return name; }
        @Override public int getLength() { return data.length; }
        @Override public boolean isNull(int row) { return nulls != null && nulls[row]; }
        @Override public String getString(int row) { return isNull(row) ? "" : String.valueOf(data[row]); }
        public long get(int row) { return data[row]; }
    }

    class DoubleVector implements ArrowColumnVector {
        private final String name;
        private final double[] data;
        private final boolean[] nulls;

        public DoubleVector(String name, double[] data, boolean[] nulls) {
            this.name = name;
            this.data = data;
            this.nulls = nulls;
        }

        @Override public String getName() { return name; }
        @Override public int getLength() { return data.length; }
        @Override public boolean isNull(int row) { return nulls != null && nulls[row]; }
        @Override public String getString(int row) { return isNull(row) ? "" : String.valueOf(data[row]); }
        public double get(int row) { return data[row]; }
    }

    class StringVector implements ArrowColumnVector {
        private final String name;
        private final String[] data;

        public StringVector(String name, String[] data) {
            this.name = name;
            this.data = data;
        }

        @Override public String getName() { return name; }
        @Override public int getLength() { return data.length; }
        @Override public boolean isNull(int row) { return data[row] == null; }
        @Override public String getString(int row) { return data[row] != null ? data[row] : ""; }
        public String get(int row) { return data[row]; }
    }

    class BooleanVector implements ArrowColumnVector {
        private final String name;
        private final boolean[] data;
        private final boolean[] nulls;

        public BooleanVector(String name, boolean[] data, boolean[] nulls) {
            this.name = name;
            this.data = data;
            this.nulls = nulls;
        }

        @Override public String getName() { return name; }
        @Override public int getLength() { return data.length; }
        @Override public boolean isNull(int row) { return nulls != null && nulls[row]; }
        @Override public String getString(int row) { return isNull(row) ? "" : String.valueOf(data[row]); }
        public boolean get(int row) { return data[row]; }
    }
}
