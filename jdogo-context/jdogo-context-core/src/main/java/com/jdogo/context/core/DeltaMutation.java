package com.jdogo.context.core;

import java.util.Objects;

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
            case SET -> "~" + path + "=" + value;
            case ADD -> "+" + path + "=" + value;
            case REMOVE -> "-" + path;
        };
    }

    public static DeltaMutation fromWireString(String wire) {
        wire = wire.trim();
        if (wire.startsWith("~")) {
            int eq = wire.indexOf('=');
            if (eq != -1) {
                return set(wire.substring(1, eq).trim(), wire.substring(eq + 1).trim());
            }
        } else if (wire.startsWith("+")) {
            int eq = wire.indexOf('=');
            if (eq != -1) {
                return add(wire.substring(1, eq).trim(), wire.substring(eq + 1).trim());
            }
        } else if (wire.startsWith("-")) {
            return remove(wire.substring(1).trim());
        }
        throw new IllegalArgumentException("Invalid delta mutation wire string: " + wire);
    }
}
