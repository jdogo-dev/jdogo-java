package com.jdogo.context.core;

import com.jdogo.core.doc.DocBinder;
import com.jdogo.core.doc.DocCodec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The text rules shared by snapshots, deltas and envelopes. Python and TypeScript implement the same rules
 * ({@code jdogo.context}), and {@code context_vectors.json} checks that all three write identical bytes.
 *
 * <ul>
 *   <li>A value is one JDogo inline value: {@code 1}, {@code "1"}, {@code [a,b]}, {@code {k:v}}, {@code ~}.</li>
 *   <li>A key or path part is written bare when it is a simple name ({@code [A-Za-z_$][A-Za-z0-9_$-]*}),
 *       otherwise as a JSON string. Path parts are joined with {@code .}.</li>
 *   <li>The state hash is SHA-256 over {@code key=value;} for every top-level entry, as written, sorted by the
 *       UTF-8 bytes of the key.</li>
 *   <li>Tenant and context IDs match {@code [A-Za-z0-9][A-Za-z0-9._@-]{0,127}}.</li>
 * </ul>
 */
public final class ContextWire {

    private static final Pattern SIMPLE = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$-]*");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@-]{0,127}");

    private ContextWire() {}

    /** Checks a tenant or context ID; throws IllegalArgumentException otherwise. */
    public static String checkId(String what, String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException(what + " must be 1-128 letters, digits or . _ @ - (starting with a letter or digit): " + id);
        }
        return id;
    }

    /** One value as JDogo inline text. */
    public static String encodeValue(Object value) {
        return DocCodec.encodeValue(DocBinder.toTree(value));
    }

    /** Reads one inline value. Text that is not valid JDogo (from 1.x-era writers) is kept as a string. */
    public static Object decodeValue(String raw) {
        try {
            return DocCodec.decode(raw);
        } catch (IllegalArgumentException e) {
            return raw;
        }
    }

    /** A key or path part, bare or quoted. */
    public static String encodeKey(String key) {
        return SIMPLE.matcher(key).matches() ? key : quote(key);
    }

    /** A path from its parts. */
    public static String joinPath(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append('.');
            sb.append(encodeKey(p));
        }
        return sb.toString();
    }

    /** Appends one part to an encoded path. */
    public static String childPath(String encodedPrefix, String key) {
        return encodedPrefix.isEmpty() ? encodeKey(key) : encodedPrefix + "." + encodeKey(key);
    }

    /** The parts of an encoded path. A bare path such as {@code a.b} has two parts; {@code "a.b"} has one. */
    public static List<String> splitPath(String path) {
        List<String> parts = new ArrayList<>();
        int i = 0, n = path.length();
        if (n == 0) throw new IllegalArgumentException("Empty path");
        while (true) {
            if (path.charAt(i) == '"') {
                int end = closingQuote(path, i);
                parts.add(decodeKey(path.substring(i, end + 1)));
                i = end + 1;
            } else {
                int dot = path.indexOf('.', i);
                int end = dot == -1 ? n : dot;
                if (end == i) throw new IllegalArgumentException("Bad path: " + path);
                parts.add(path.substring(i, end));
                i = end;
            }
            if (i == n) return parts;
            if (path.charAt(i) != '.' || i + 1 == n) throw new IllegalArgumentException("Bad path: " + path);
            i++;
        }
    }

    /**
     * Splits {@code key=value} at the first {@code =} outside a quoted key. Returns {encodedKey, rawValue}.
     */
    public static String[] splitEntry(String line) {
        int eq = -1;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') i = closingQuote(line, i);
            else if (c == '=') { eq = i; break; }
        }
        if (eq < 1) throw new IllegalArgumentException("Expected key=value: " + line);
        return new String[] {line.substring(0, eq), line.substring(eq + 1)};
    }

    /** The plain key from its encoded form. */
    public static String decodeKey(String encoded) {
        if (!encoded.startsWith("\"")) return encoded;
        Object v = DocCodec.decode(encoded);
        if (!(v instanceof String s)) throw new IllegalArgumentException("Bad quoted key: " + encoded);
        return s;
    }

    /** SHA-256 hex over the entries as written, sorted by the UTF-8 bytes of the encoded key. */
    public static String hash(List<String[]> encodedEntries) {
        List<String[]> sorted = new ArrayList<>(encodedEntries);
        sorted.sort((a, b) -> compareUtf8(a[0], b[0]));
        StringBuilder sb = new StringBuilder();
        for (String[] e : sorted) sb.append(e[0]).append('=').append(e[1]).append(';');
        return sha256Hex(sb.toString());
    }

    /** The hash of a state map, encoding each entry. */
    public static String hashState(Map<String, Object> state) {
        List<String[]> entries = new ArrayList<>(state.size());
        for (Map.Entry<String, Object> e : state.entrySet()) {
            entries.add(new String[] {encodeKey(e.getKey()), encodeValue(e.getValue())});
        }
        return hash(entries);
    }

    static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : d) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** JSON string literal: escapes {@code "}, {@code \}, and control characters; everything else as is. */
    static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    private static int closingQuote(String s, int open) {
        for (int i = open + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') i++;
            else if (c == '"') return i;
        }
        throw new IllegalArgumentException("Unclosed quote: " + s);
    }

    private static int compareUtf8(String a, String b) {
        byte[] x = a.getBytes(StandardCharsets.UTF_8), y = b.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int c = Integer.compare(x[i] & 0xff, y[i] & 0xff);
            if (c != 0) return c;
        }
        return Integer.compare(x.length, y.length);
    }
}
