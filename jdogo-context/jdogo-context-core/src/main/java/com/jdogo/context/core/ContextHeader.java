package com.jdogo.context.core;

import java.util.ArrayList;
import java.util.List;

/** Line handling shared by snapshots and deltas. */
final class ContextHeader {

    private ContextHeader() {}

    /** Lines without their \n or \r\n; nothing else is trimmed, so values keep their spaces. */
    static List<String> lines(String wire) {
        if (wire == null || wire.isEmpty()) throw new IllegalArgumentException("Empty context text");
        List<String> out = new ArrayList<>();
        for (String line : wire.split("\n", -1)) {
            out.add(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
        }
        return out;
    }

    /** The lines between the header and {@code @end}; fails if {@code @end} is missing. */
    static List<String> body(List<String> lines) {
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).equals("@end")) return lines.subList(1, i);
        }
        throw new IllegalArgumentException("Context text is cut short: no @end line");
    }

    static String attr(String header, String name) {
        String[] tokens = header.split(" ");
        for (int i = 0; i < tokens.length - 1; i++) {
            if (tokens[i].equals(name)) return tokens[i + 1];
        }
        return null;
    }

    static long longAttr(String header, String name) {
        String v = attr(header, name);
        if (v == null) throw new IllegalArgumentException("Missing " + name + " in: " + header);
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Bad " + name + " in: " + header);
        }
    }
}
