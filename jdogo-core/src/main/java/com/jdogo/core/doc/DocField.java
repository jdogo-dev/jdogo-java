package com.jdogo.core.doc;

import java.util.List;
import java.util.Map;

/**
 * Cohesive AST node representing a column field, structural nesting,
 * and column transforms (delta, dictionary, const, prefix, RLE repeat).
 */
public class DocField {
    public static final int ANY = 0;
    public static final int OBJ = 1;
    public static final int ARR = 2;
    public static final int CONST = 3;
    public static final int DICT = 4;
    public static final int PREFIX = 5;
    public static final int DELTA = 6;

    public final String name;
    public int kind = ANY;
    public List<DocField> sub;
    public boolean wrapped;
    public Object constVal;
    public List<String> dict;
    public Map<String, Integer> dictIndex;
    public String prefix;
    public boolean delta;
    public long prev;
    public Object prevVal;

    public DocField(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    public int kind() {
        return kind;
    }

    public void reset() {
        prev = 0;
        prevVal = null;
        if (sub != null) {
            for (DocField f : sub) f.reset();
        }
    }

    public boolean isRepeatShorter(Object v) {
        if (v instanceof String s) {
            return s.length() > 1 || DocEscaper.needsQuoteValue(s, false, false);
        }
        if (v instanceof Boolean) return false; // ",true" is one token, ",^," two or three: see DocCodec
        if (v instanceof Number n) {
            if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) {
                long l = n.longValue();
                return l <= -10 || l >= 10;
            }
            return true;
        }
        return false;
    }
}
