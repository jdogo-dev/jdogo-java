package com.jdogo.core.lexer;

import java.io.IOException;
import java.io.Writer;

public final class StringEscapeUtils {

    private StringEscapeUtils() {}

    public static String escape(String s) {
        if (s == null) return null;
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '|' -> sb.append("\\|");
                case ',' -> sb.append("\\,");
                case '!' -> sb.append("\\!");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 32 || c == 127) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    public static void escapeTo(String s, Writer writer) throws IOException {
        if (s == null) return;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> writer.write("\\\\");
                case '"' -> writer.write("\\\"");
                case '|' -> writer.write("\\|");
                case ',' -> writer.write("\\,");
                case '!' -> writer.write("\\!");
                case '\n' -> writer.write("\\n");
                case '\r' -> writer.write("\\r");
                case '\t' -> writer.write("\\t");
                default -> {
                    if (c < 32 || c == 127) {
                        writer.write(String.format("\\u%04x", (int) c));
                    } else {
                        writer.write(c);
                    }
                }
            }
        }
    }

    public static String unescape(String s) {
        if (s == null) return null;
        if (s.indexOf('\\') == -1) return s;

        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        int len = s.length();
        while (i < len) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < len) {
                char next = s.charAt(i + 1);
                switch (next) {
                    case '\\' -> { sb.append('\\'); i += 2; }
                    case '"' -> { sb.append('"'); i += 2; }
                    case '|' -> { sb.append('|'); i += 2; }
                    case ',' -> { sb.append(','); i += 2; }
                    case '!' -> { sb.append('!'); i += 2; }
                    case 'n' -> { sb.append('\n'); i += 2; }
                    case 'r' -> { sb.append('\r'); i += 2; }
                    case 't' -> { sb.append('\t'); i += 2; }
                    case 'u' -> {
                        if (i + 5 < len) {
                            String hex = s.substring(i + 2, i + 6);
                            try {
                                int code = Integer.parseInt(hex, 16);
                                sb.append((char) code);
                                i += 6;
                            } catch (NumberFormatException e) {
                                sb.append(c);
                                i++;
                            }
                        } else {
                            sb.append(c);
                            i++;
                        }
                    }
                    default -> {
                        sb.append(next);
                        i += 2;
                    }
                }
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }
}
