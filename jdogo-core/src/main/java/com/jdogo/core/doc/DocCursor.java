package com.jdogo.core.doc;

/**
 * Zero-allocation token cursor for fast JDogo document parsing with rich syntax diagnostics.
 */
public class DocCursor {
    public final String s;
    public final int maxDepth;
    public final int maxCollection;
    public int p;
    public int depth;
    public boolean started;

    private static final ThreadLocal<String[]> STRING_CACHE = ThreadLocal.withInitial(() -> new String[256]);

    public DocCursor(String s, int maxDepth, int maxCollection) {
        this.s = s;
        this.maxDepth = maxDepth;
        this.maxCollection = maxCollection;
    }

    public boolean eof() {
        return p >= s.length();
    }

    public char peek() {
        return s.charAt(p);
    }

    public void expect(char c) {
        if (eof() || s.charAt(p) != c) throw err("expected '" + c + "'");
        p++;
    }

    public void enter() {
        if (++depth > maxDepth) {
            throw new IllegalArgumentException("Maximum deserialization depth exceeded: " + depth + " > " + maxDepth);
        }
    }

    public void leave() {
        depth--;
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
        int idx = h & 255;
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
