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
