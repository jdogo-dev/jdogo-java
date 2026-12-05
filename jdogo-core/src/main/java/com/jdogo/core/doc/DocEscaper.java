package com.jdogo.core.doc;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * High-performance string escaping, delimiter validation, and token formatting
 * using branchless 128-byte lookup tables.
 */
public final class DocEscaper {

    private DocEscaper() {}

    public static final boolean[] UNSAFE_PLAIN = new boolean[128];
    public static final boolean[] UNSAFE_WRAP = new boolean[128];
    public static final boolean[] UNSAFE_KEY = new boolean[128];
    public static final boolean[] STOP_NORMAL = new boolean[128];
    public static final boolean[] STOP_WRAP = new boolean[128];
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static {
        for (int i = 0; i < 0x20; i++) {
            UNSAFE_PLAIN[i] = true;
            UNSAFE_WRAP[i] = true;
            UNSAFE_KEY[i] = true;
        }
        for (char c : new char[]{',', '[', ']', '{', '}', '\"', '\\', ';'}) {
            UNSAFE_PLAIN[c] = true;
            UNSAFE_WRAP[c] = true;
        }
        UNSAFE_WRAP['('] = true;
        UNSAFE_WRAP[')'] = true;

        for (char c : new char[]{',', '[', ']', '{', '}', '(', ')', '\"', '\\', ';', '=', ':', '@', '?', '+', '^', '$'}) {
            UNSAFE_KEY[c] = true;
        }

        for (char ch : new char[]{',', ']', '}', ';', '\n', '\r'}) {
            STOP_NORMAL[ch] = true;
            STOP_WRAP[ch] = true;
        }
        STOP_WRAP[')'] = true;
    }

    public static boolean unsafeChar(char ch, boolean inWrap) {
        if (ch < 128) return inWrap ? UNSAFE_WRAP[ch] : UNSAFE_PLAIN[ch];
        return false;
    }

    /** Leading or trailing space or tab: readers ignore whitespace around unquoted text, as JSON does. */
    public static boolean edgeSpace(String s) {
        int n = s.length();
        if (n == 0) return false;
        char a = s.charAt(0), b = s.charAt(n - 1);
        return a == ' ' || a == '\t' || b == ' ' || b == '\t';
    }

    public static boolean needsQuoteRaw(String s, boolean inWrap, boolean prefix) {
        int n = s.length();
        if (n == 0 || edgeSpace(s)) return true;
        for (int i = 0; i < n; i++) {
            char ch = s.charAt(i);
            if (unsafeChar(ch, inWrap) || (prefix && (ch == '+' || ch == '$' || ch == '^'))) return true;
        }
        return false;
    }

    public static boolean needsQuoteValue(String s, boolean inWrap, boolean top) {
        int n = s.length();
        if (n == 0 || edgeSpace(s)) return true;
        // At the top level, text a reader would take for something else: a document header ('@'), a byte-order
        // mark (dropped by every reader) or the typed marker ("!JDOGO/", read as typed JDogo).
        if (top && (s.charAt(0) == '@' || s.charAt(0) == '\uFEFF' || s.startsWith("!JDOGO/"))) return true;
        for (int i = 0; i < n; i++) if (unsafeChar(s.charAt(i), inWrap)) return true;
        if (n == 1) {
            char c = s.charAt(0);
            if (c == '~' || c == '^') return true;
        } else if (n == 4) {
            if ("true".equals(s) || "null".equals(s)) return true;
        } else if (n == 5) {
            if ("false".equals(s)) return true;
        }
        return looksNumeric(s);
    }

    public static boolean looksNumeric(String s) {
        int n = s.length();
        if (n == 0) return false;
        char c0 = s.charAt(0);
        if (c0 != '-' && c0 != '.' && (c0 < '0' || c0 > '9')) return false;
        int i = 0;
        if (c0 == '-') i++;
        int ds = i;
        while (i < n && isDigit(s.charAt(i))) i++;
        int intDigits = i - ds, frac = 0;
        if (i < n && s.charAt(i) == '.') {
            i++;
            int fs = i;
            while (i < n && isDigit(s.charAt(i))) i++;
            frac = i - fs;
            if (frac == 0) return false;
        }
        if (intDigits == 0 && frac == 0) return false;
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
            int es = i;
            while (i < n && isDigit(s.charAt(i))) i++;
            if (i == es) return false;
        }
        return i == n;
    }

    public static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    public static void writeString(StringBuilder sb, String s, boolean inWrap, boolean top) {
        if (needsQuoteValue(s, inWrap, top)) quote(sb, s); else sb.append(s);
    }

    public static void writeRawString(StringBuilder sb, String s, boolean inWrap, boolean top) {
        if (needsQuoteRaw(s, inWrap, false)) quote(sb, s); else sb.append(s);
    }

    public static void writeKey(StringBuilder sb, String k) {
        int n = k.length();
        if (n == 0 || edgeSpace(k)) {
            quote(sb, k);
            return;
        }
        for (int i = 0; i < n; i++) {
            char ch = k.charAt(i);
            if (ch < 128 && UNSAFE_KEY[ch]) {
                quote(sb, k);
                return;
            }
        }
        sb.append(k);
    }

    public static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        quote(sb, s);
        return sb.toString();
    }

    public static void quote(StringBuilder sb, String s) {
        int n = s.length();
        boolean hasEscape = false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == '\"' || c == '\\') {
                hasEscape = true;
                break;
            }
        }

        sb.append('\"');
        if (!hasEscape) {
            sb.append(s);
        } else {
            for (int i = 0; i < n; i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '\"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    default -> {
                        if (c < 0x20) {
                            sb.append("\\u00");
                            sb.append(HEX[(c >> 4) & 0x0f]);
                            sb.append(HEX[c & 0x0f]);
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
        }
        sb.append('\"');
    }

    public static void appendNumToken(StringBuilder sb, Number n) {
        if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte || n instanceof BigInteger) {
            sb.append(n);
            return;
        } else if (n instanceof BigDecimal bd) {
            if (bd.scale() > 0) {
                BigDecimal st = bd.stripTrailingZeros();
                if (st.scale() <= 0 && st.precision() - st.scale() <= 18) {
                    sb.append(st.toBigInteger());
                    return;
                }
            }
            appendTrimmed(sb, bd.toString());
        } else if (n instanceof Float fl) {
            if (fl.isNaN() || fl.isInfinite()) { sb.append("null"); return; }
            float f = fl;
            if (f == Math.rint(f) && Math.abs(f) < 1e7f) {
                sb.append((long) f);
                return;
            }
            appendTrimmed(sb, Float.toString(f));
        } else {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) { sb.append("null"); return; }
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d);
                return;
            }
            appendTrimmed(sb, Double.toString(d));
        }
    }

    public static void appendDouble(StringBuilder sb, double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            sb.append("null");
            return;
        }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) {
            // A whole double is written as an integer (42.0 -> 42, -0.0 -> 0), as Python and TypeScript do,
            // so the same JSON gives the same bytes in every SDK (spec 2.3 rule 5.2).
            sb.append((long) d);
            return;
        }
        String s = jsNumber(d);
        if (s.startsWith("0.")) {
            sb.append(s, 1, s.length());
        } else if (s.startsWith("-0.")) {
            sb.append('-');
            sb.append(s, 2, s.length());
        } else {
            sb.append(s);
        }
    }

    /**
     * The shortest digits of d, spelled as ECMAScript's Number.prototype.toString spells them (spec 2.3 rule 5.7):
     * plain decimals from 1e-6 up to 1e21, otherwise d.ddde+N / d.ddde-N. Every SDK writes compact numbers this way.
     */
    /** Java 19 and later print the shortest digits (JDK-4511638); Java 17 and 18 sometimes print more ("4.9E-324"). */
    private static final boolean SHORTEST_TO_STRING = Runtime.version().feature() >= 19;

    /** The shortest decimal that reads back as d; on newer JVMs this is Double.toString's digits. */
    private static java.math.BigDecimal shortest(double a) {
        java.math.BigDecimal bd = new java.math.BigDecimal(Double.toString(a)).stripTrailingZeros();
        int k = bd.precision();
        if (SHORTEST_TO_STRING || k <= 1) return bd;
        // Reading back is monotone in the digit count (more digits are never further from a), so if no decimal
        // one digit shorter reads back as a, Double.toString's digits are already the shortest: the usual case,
        // one cheap check. Otherwise search up from 1 digit for the closest shortest one, as Python and ECMAScript do.
        java.math.BigDecimal shorter = bd.round(new java.math.MathContext(k - 1, java.math.RoundingMode.HALF_EVEN));
        if (shorter.doubleValue() != a) return bd;
        java.math.BigDecimal exact = new java.math.BigDecimal(a);
        for (int p = 1; p < k; p++) {
            java.math.BigDecimal c = exact.round(new java.math.MathContext(p, java.math.RoundingMode.HALF_EVEN));
            if (c.doubleValue() == a) return c.stripTrailingZeros();
        }
        return bd;
    }

    /** The number as ECMAScript writes it (the shortest digits that read back as the same double). */
    public static String jsNumber(double d) {
        java.math.BigDecimal bd = shortest(Math.abs(d));
        String digits = bd.unscaledValue().toString();
        int k = digits.length();
        int n = k - bd.scale();   // d = 0.digits x 10^n
        StringBuilder out = new StringBuilder(d < 0 ? "-" : "");
        if (k <= n && n <= 21) {
            out.append(digits).append("0".repeat(n - k));
        } else if (0 < n && n <= 21) {
            out.append(digits, 0, n).append('.').append(digits, n, k);
        } else if (-6 < n && n <= 0) {
            out.append("0.").append("0".repeat(-n)).append(digits);
        } else {
            int e = n - 1;
            out.append(digits.charAt(0));
            if (k > 1) out.append('.').append(digits, 1, k);
            out.append('e').append(e >= 0 ? "+" : "-").append(Math.abs(e));
        }
        return out.toString();
    }

    private static void appendTrimmed(StringBuilder sb, String s) {
        if (s.startsWith("0.")) {
            sb.append(s, 1, s.length());
        } else if (s.startsWith("-0.")) {
            sb.append('-');
            sb.append(s, 2, s.length());
        } else {
            sb.append(s);
        }
    }

    public static String numToken(Number n) {
        String s;
        if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte || n instanceof BigInteger) {
            return n.toString();
        } else if (n instanceof BigDecimal bd) {
            if (bd.scale() > 0) {
                BigDecimal st = bd.stripTrailingZeros();
                if (st.scale() <= 0 && st.precision() - st.scale() <= 18) return st.toBigInteger().toString();
            }
            s = bd.toString();
        } else if (n instanceof Float fl) {
            if (fl.isNaN() || fl.isInfinite()) return "null";
            float f = fl;
            if (f == Math.rint(f) && Math.abs(f) < 1e7f) return Long.toString((long) f);
            s = Float.toString(f);
        } else {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return "null";
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
            s = Double.toString(d);
        }
        if (s.startsWith("0.")) return s.substring(1);
        if (s.startsWith("-0.")) return "-" + s.substring(2);
        return s;
    }
}
