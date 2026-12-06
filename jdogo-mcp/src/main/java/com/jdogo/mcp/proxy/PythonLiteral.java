package com.jdogo.mcp.proxy;

/**
 * Reads the Python literal text that many Python MCP servers send instead of JSON (the {@code str()} of a
 * list of dicts: {@code [{'id': 1, 'name': 'Ana', 'paid': True, 'note': None}]}) and writes the same value as
 * JSON text, or returns null (spec 2.4 rule 3.7).
 *
 * <p>Only what maps to JSON exactly is accepted: dicts with string keys, lists, strings, integers, floats,
 * {@code True}, {@code False} and {@code None}. Everything else returns null and the block is forwarded as it
 * came: tuples, sets, bytes, string prefixes, {@code Decimal(...)}, {@code datetime(...)}, {@code inf} and
 * {@code nan}, trailing commas, adjacent strings, escapes other than backslash followed by one of
 * {@code \\ ' " n r t}, {@code x} and two hex digits, {@code u} and four, or {@code U} and eight, and code points that are surrogates or beyond U+10FFFF. Numbers keep their spelling, so the JSON
 * rules that follow (rule 3.2) decide them exactly as they decide JSON numbers.
 */
final class PythonLiteral {
    private static final int MAX_DEPTH = 64;

    private final String s;
    private int i;
    private final StringBuilder out = new StringBuilder();

    private PythonLiteral(String s) {
        this.s = s;
    }

    /** The JSON text for a Python literal whose top level is a dict or a list, or null. */
    static String toJson(String text) {
        PythonLiteral p = new PythonLiteral(text);
        try {
            p.ws();
            if (p.i >= text.length() || (text.charAt(p.i) != '[' && text.charAt(p.i) != '{')) return null;
            p.value(0);
            p.ws();
            return p.i == text.length() ? p.out.toString() : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static IllegalArgumentException no() {
        return new IllegalArgumentException();
    }

    private void ws() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
    }

    private boolean word(String w) {
        if (!s.startsWith(w, i)) return false;
        int end = i + w.length();
        if (end < s.length() && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '_')) return false;
        i = end;
        return true;
    }

    private void value(int depth) {
        if (depth > MAX_DEPTH || i >= s.length()) throw no();
        char c = s.charAt(i);
        if (c == '{') {
            dict(depth);
        } else if (c == '[') {
            list(depth);
        } else if (c == '\'' || c == '"') {
            out.append(jsonString(string()));
        } else if (c == '-' || (c >= '0' && c <= '9')) {
            number();
        } else if (word("True")) {
            out.append("true");
        } else if (word("False")) {
            out.append("false");
        } else if (word("None")) {
            out.append("null");
        } else {
            throw no();
        }
    }

    private void dict(int depth) {
        i++; // {
        out.append('{');
        ws();
        if (i < s.length() && s.charAt(i) == '}') {
            i++;
            out.append('}');
            return;
        }
        while (true) {
            ws();
            if (i >= s.length() || (s.charAt(i) != '\'' && s.charAt(i) != '"')) throw no(); // keys are strings
            out.append(jsonString(string()));
            ws();
            if (i >= s.length() || s.charAt(i) != ':') throw no();
            i++;
            out.append(':');
            ws();
            value(depth + 1);
            ws();
            if (i >= s.length()) throw no();
            char c = s.charAt(i++);
            if (c == '}') {
                out.append('}');
                return;
            }
            if (c != ',') throw no();
            out.append(',');
        }
    }

    private void list(int depth) {
        i++; // [
        out.append('[');
        ws();
        if (i < s.length() && s.charAt(i) == ']') {
            i++;
            out.append(']');
            return;
        }
        while (true) {
            ws();
            value(depth + 1);
            ws();
            if (i >= s.length()) throw no();
            char c = s.charAt(i++);
            if (c == ']') {
                out.append(']');
                return;
            }
            if (c != ',') throw no();
            out.append(',');
        }
    }

    /** Integers as -?(0|[1-9][0-9]*); floats with a fraction and/or an exponent, as Python's repr writes them. */
    private void number() {
        int start = i;
        if (s.charAt(i) == '-') i++;
        int intStart = i;
        while (i < s.length() && Character.isDigit(s.charAt(i)) && s.charAt(i) < 128) i++;
        int intLen = i - intStart;
        if (intLen == 0 || (intLen > 1 && s.charAt(intStart) == '0')) throw no();
        if (i < s.length() && s.charAt(i) == '.') {
            i++;
            int f = i;
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
            if (i == f) throw no();
        }
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
            int e = i;
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
            if (i == e) throw no();
        }
        // A number runs into a letter, digit, quote or another dot: not a literal this reader accepts (1j, 1_000, 1.2.3)
        if (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '\'' || c == '"') throw no();
        }
        out.append(s, start, i);
    }

    /** One quoted string, no prefix; the next character after it must not start another string. */
    private String string() {
        char q = s.charAt(i++);
        StringBuilder b = new StringBuilder();
        while (true) {
            if (i >= s.length()) throw no();
            char c = s.charAt(i++);
            if (c == q) break;
            if (c == '\n' || c == '\r') throw no();
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (i >= s.length()) throw no();
            char e = s.charAt(i++);
            switch (e) {
                case '\\', '\'', '"' -> b.append(e);
                case 'n' -> b.append('\n');
                case 'r' -> b.append('\r');
                case 't' -> b.append('\t');
                case 'x' -> b.appendCodePoint(hex(2));
                case 'u' -> b.appendCodePoint(hex(4));
                case 'U' -> b.appendCodePoint(hex(8));
                default -> throw no();
            }
        }
        // 'a' 'b' is one string in Python; this reader does not join them
        int j = i;
        while (j < s.length() && (s.charAt(j) == ' ' || s.charAt(j) == '\t')) j++;
        if (j < s.length() && (s.charAt(j) == '\'' || s.charAt(j) == '"')) throw no();
        return b.toString();
    }

    private int hex(int n) {
        if (i + n > s.length()) throw no();
        int v = 0;
        for (int k = 0; k < n; k++) {
            int d = Character.digit(s.charAt(i + k), 16);
            if (d < 0 || s.charAt(i + k) > 127) throw no();
            v = v * 16 + d;
        }
        i += n;
        if (v > 0x10FFFF || (v >= 0xD800 && v <= 0xDFFF)) throw no();
        return v;
    }

    /** A JSON string: quote, backslash and control characters escaped, everything else as it is. */
    private static String jsonString(String v) {
        StringBuilder b = new StringBuilder(v.length() + 2).append('"');
        for (int k = 0; k < v.length(); k++) {
            char c = v.charAt(k);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
