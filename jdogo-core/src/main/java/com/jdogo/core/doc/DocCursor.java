package com.jdogo.core.doc;

/**
 * Zero-allocation token cursor for fast JDogo document parsing with rich syntax diagnostics.
 */
public class DocCursor {
    public final String s;
    public final int maxDepth;
    public final int maxCollection;
    /** Characters the document may copy through constants, dictionaries, prefixes, suffixes and '^' (spec 2.3.2). */
    public final long maxExpansion;
    /** Characters copied so far (spec 2.3.2 rule 8.1); a streaming reader sets it back to 0 for each row. */
    public long expansion;
    public int p;
    public int depth;
    public boolean started;

    private static final ThreadLocal<String[]> STRING_CACHE = ThreadLocal.withInitial(() -> new String[512]);

    /** Spec 2.3.2 rule 8.2: the default expansion limit. */
    public static final long DEFAULT_MAX_EXPANSION = 50_000_000L;

    public DocCursor(String s, int maxDepth, int maxCollection) {
        this(s, maxDepth, maxCollection, DEFAULT_MAX_EXPANSION);
    }

    public DocCursor(String s, int maxDepth, int maxCollection, long maxExpansion) {
        this.s = s;
        this.maxDepth = maxDepth;
        this.maxCollection = maxCollection;
        this.maxExpansion = maxExpansion;
    }

    /** Counts a copied value (spec 2.3.2 rule 8.1) and fails past the expansion limit (rule 8.2). */
    public void copy(int size) {
        expansion += size;
        if (expansion > maxExpansion) {
            throw new DocLimitException("Maximum expansion exceeded: more than " + maxExpansion
                    + " characters copied by constants, dictionaries, prefixes, suffixes and '^' cells");
        }
    }

    public boolean eof() {
        return p >= s.length();
    }

    public char peek() {
        return s.charAt(p);
    }

    public void expect(char c) {
        // Windows line endings: "\r\n" between lines reads as "\n" (spec 2.0 section 1), as in the other SDKs.
        if (c == '\n' && p + 1 < s.length() && s.charAt(p) == '\r' && s.charAt(p + 1) == '\n') p++;
        if (eof() || s.charAt(p) != c) throw err("expected '" + c + "'");
        p++;
    }

    public void enter() {
        if (++depth > maxDepth) {
            throw new DocLimitException("Maximum deserialization depth exceeded: " + depth + " > " + maxDepth);
        }
    }

    public void leave() {
        depth--;
    }

    /**
     * Vectorized 4-character unrolled delimiter scanner.
     */
    public static int scanToStop(String s, int p, int len, boolean[] stop) {
        while (p + 3 < len) {
            char c0 = s.charAt(p);
            char c1 = s.charAt(p + 1);
            char c2 = s.charAt(p + 2);
            char c3 = s.charAt(p + 3);
            if ((c0 < 128 && stop[c0]) || (c1 < 128 && stop[c1]) || (c2 < 128 && stop[c2]) || (c3 < 128 && stop[c3])) {
                break;
            }
            p += 4;
        }
        while (p < len) {
            char ch = s.charAt(p);
            if (ch < 128 && stop[ch]) break;
            p++;
        }
        return p;
    }

    /**
     * Flyweight string interning for short strings (&le; 32 chars) avoiding redundant heap allocations.
     */
    public static String internSub(String s, int st, int end) {
        int len = end - st;
        if (len == 0) return "";
        if (len > 32) return s.substring(st, end);
        int h = 0;
        for (int i = st; i < end; i++) h = 31 * h + s.charAt(i);
        int idx = h & 511;
        String[] cache = STRING_CACHE.get();
        String cached = cache[idx];
        if (cached != null && cached.length() == len) {
            boolean eq = true;
            for (int i = 0; i < len; i++) {
                if (cached.charAt(i) != s.charAt(st + i)) { eq = false; break; }
            }
            if (eq) return cached;
        }
        String str = s.substring(st, end);
        cache[idx] = str;
        return str;
    }

    public IllegalArgumentException err(String msg) {
        int line = 1;
        int col = 1;
        int lineStart = 0;
        int limit = Math.min(p, s.length());
        for (int i = 0; i < limit; i++) {
            if (s.charAt(i) == '\n') {
                line++;
                col = 1;
                lineStart = i + 1;
            } else {
                col++;
            }
        }
        int lineEnd = s.indexOf('\n', p);
        if (lineEnd < 0) lineEnd = s.length();
        String snippet = s.substring(lineStart, lineEnd);
        int caretPos = col - 1;
        if (snippet.length() > 80) {
            int startOffset = Math.max(0, col - 40);
            snippet = snippet.substring(startOffset, Math.min(snippet.length(), startOffset + 80));
            caretPos = col - 1 - startOffset;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Invalid JDogo document at line ").append(line).append(", col ").append(col)
          .append(" (offset ").append(p).append("): ").append(msg).append("\n  ")
          .append(snippet).append("\n  ");
        for (int i = 0; i < Math.max(0, caretPos); i++) sb.append(' ');
        sb.append('^');
        return new IllegalArgumentException(sb.toString());
    }
}
