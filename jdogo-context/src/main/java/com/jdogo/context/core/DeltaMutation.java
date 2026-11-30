package com.jdogo.context.core;

/**
 * One change in a delta: {@code ~path=value} (set), {@code +path=value} (add) or {@code -path} (remove).
 * The path is in its written form: simple names joined with {@code .}, other names quoted
 * (see {@link ContextWire#splitPath(String)}). The value is a JDogo inline value.
 */
public record DeltaMutation(Type type, String path, Object value) {

    public enum Type {
        SET,    // ~path=val
        ADD,    // +path=val
        REMOVE  // -path
    }

    public static DeltaMutation set(String path, Object value) {
        return new DeltaMutation(Type.SET, path, value);
    }

    public static DeltaMutation add(String path, Object value) {
        return new DeltaMutation(Type.ADD, path, value);
    }

    public static DeltaMutation remove(String path) {
        return new DeltaMutation(Type.REMOVE, path, null);
    }

    public String toWireString() {
        return switch (type) {
            case SET -> "~" + path + "=" + ContextWire.encodeValue(value);
            case ADD -> "+" + path + "=" + ContextWire.encodeValue(value);
            case REMOVE -> "-" + path;
        };
    }

    public static DeltaMutation fromWireString(String wire) {
        if (wire == null || wire.length() < 2) throw new IllegalArgumentException("Invalid delta line: " + wire);
        char op = wire.charAt(0);
        String rest = wire.substring(1);
        if (op == '-') {
            ContextWire.splitPath(rest);
            return remove(rest);
        }
        if (op != '~' && op != '+') throw new IllegalArgumentException("Invalid delta line: " + wire);
        String[] kv = ContextWire.splitEntry(rest);
        ContextWire.splitPath(kv[0]);
        Object value = ContextWire.decodeValue(kv[1]);
        return op == '~' ? set(kv[0], value) : add(kv[0], value);
    }
}
