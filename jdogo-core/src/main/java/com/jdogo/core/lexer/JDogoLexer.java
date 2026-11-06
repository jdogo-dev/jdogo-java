package com.jdogo.core.lexer;

import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.SecurityLimitExceededException;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;

public class JDogoLexer {

    private final Reader reader;
    private final long maxBytes;
    private long bytesRead = 0;

    private int current;
    private int line = 1;
    private int column = 0;

    private JDogoToken currentToken;

    public JDogoLexer(Reader reader, long maxBytes) {
        this.reader = reader;
        this.maxBytes = maxBytes;
        advance();
    }

    public JDogoLexer(String input, long maxBytes) {
        this(new StringReader(input), maxBytes);
    }

    public JDogoToken current() {
        return currentToken;
    }

    public JDogoToken next() {
        currentToken = readNextToken();
        return currentToken;
    }

    private void advance() {
        try {
            current = reader.read();
            if (current != -1) {
                bytesRead++;
                if (bytesRead > maxBytes) {
                    throw new SecurityLimitExceededException("Payload size limit exceeded: " + bytesRead + " > " + maxBytes);
                }
                if (current == '\n') {
                    line++;
                    column = 0;
                } else {
                    column++;
                }
            }
        } catch (IOException e) {
            throw new JDogoDeserializationException("IO error reading payload at " + line + ":" + column, e);
        }
    }

    private void skipWhitespaceExceptNewline() {
        while (current != -1 && (current == ' ' || current == '\t' || current == '\r')) {
            advance();
        }
    }

    private JDogoToken readNextToken() {
        skipWhitespaceExceptNewline();

        if (current == -1) {
            return JDogoToken.eof(line, column);
        }

        int startLine = line;
        int startCol = column;

        char c = (char) current;

        // Check single character delimiters
        switch (c) {
            case '\n' -> { advance(); return JDogoToken.of(TokenType.NEWLINE, "\n", startLine, startCol); }
            case '|' -> { advance(); return JDogoToken.of(TokenType.PIPE, "|", startLine, startCol); }
            case ',' -> { advance(); return JDogoToken.of(TokenType.COMMA, ",", startLine, startCol); }
            case ':' -> { advance(); return JDogoToken.of(TokenType.COLON, ":", startLine, startCol); }
            case '#' -> { advance(); return JDogoToken.of(TokenType.HASH, "#", startLine, startCol); }
            case '{' -> { advance(); return JDogoToken.of(TokenType.LBRACE, "{", startLine, startCol); }
            case '}' -> { advance(); return JDogoToken.of(TokenType.RBRACE, "}", startLine, startCol); }
            case '[' -> { advance(); return JDogoToken.of(TokenType.LBRACKET, "[", startLine, startCol); }
            case ']' -> { advance(); return JDogoToken.of(TokenType.RBRACKET, "]", startLine, startCol); }
            case '<' -> { advance(); return JDogoToken.of(TokenType.LANGLE, "<", startLine, startCol); }
            case '>' -> { advance(); return JDogoToken.of(TokenType.RANGLE, ">", startLine, startCol); }
            case '~' -> { advance(); return JDogoToken.of(TokenType.TILDE, "~", startLine, startCol); }
            case '+' -> { advance(); return JDogoToken.of(TokenType.PLUS, "+", startLine, startCol); }
            case '=' -> { advance(); return JDogoToken.of(TokenType.EQUALS, "=", startLine, startCol); }
            case '!' -> {
                advance();
                // Check if it is a directive like !JDOGO/2
                if (Character.isLetter(current)) {
                    StringBuilder sb = new StringBuilder("!");
                    while (current != -1 && (Character.isLetterOrDigit(current) || current == '/' || current == '.' || current == '-')) {
                        sb.append((char) current);
                        advance();
                    }
                    return JDogoToken.of(TokenType.DIRECTIVE, sb.toString(), startLine, startCol);
                }
                return JDogoToken.of(TokenType.EXCLAMATION, "!", startLine, startCol);
            }
            case '@' -> {
                advance();
                StringBuilder sb = new StringBuilder("@");
                while (current != -1 && (Character.isLetterOrDigit(current) || current == '_' || current == '-')) {
                    sb.append((char) current);
                    advance();
                }
                return JDogoToken.of(TokenType.ANNOTATION, sb.toString(), startLine, startCol);
            }
            case '"' -> {
                return readQuotedString(startLine, startCol);
            }
            default -> {
                return readUnquotedToken(startLine, startCol);
            }
        }
    }

    private JDogoToken readQuotedString(int startLine, int startCol) {
        advance(); // consume opening "
        StringBuilder sb = new StringBuilder();
        while (current != -1 && current != '"') {
            if (current == '\\') {
                advance();
                if (current == -1) break;
                switch (current) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '|' -> sb.append('|');
                    case '!' -> sb.append('!');
                    case 'u' -> {
                        StringBuilder hex = new StringBuilder();
                        for (int i = 0; i < 4; i++) {
                            advance();
                            if (current != -1) hex.append((char) current);
                        }
                        try {
                            sb.append((char) Integer.parseInt(hex.toString(), 16));
                        } catch (NumberFormatException e) {
                            sb.append("?");
                        }
                    }
                    default -> sb.append((char) current);
                }
            } else {
                sb.append((char) current);
            }
            advance();
        }

        if (current == '"') {
            advance(); // consume closing "
        }
        return JDogoToken.of(TokenType.STRING, sb.toString(), startLine, startCol);
    }

    private JDogoToken readUnquotedToken(int startLine, int startCol) {
        StringBuilder sb = new StringBuilder();
        while (current != -1 && !isDelimiter((char) current)) {
            if (current == '\\') {
                advance();
                if (current != -1) {
                    sb.append((char) current);
                    advance();
                }
            } else {
                sb.append((char) current);
                advance();
            }
        }

        String raw = sb.toString().trim();

        if ("null".equals(raw)) {
            return JDogoToken.of(TokenType.NULL, "null", startLine, startCol);
        }
        if ("true".equalsIgnoreCase(raw) || "false".equalsIgnoreCase(raw)) {
            return JDogoToken.of(TokenType.BOOLEAN, raw.toLowerCase(), startLine, startCol);
        }
        if (isNumeric(raw)) {
            return JDogoToken.of(TokenType.NUMBER, raw, startLine, startCol);
        }

        return JDogoToken.of(TokenType.STRING, raw, startLine, startCol);
    }

    private boolean isDelimiter(char c) {
        return c == '|' || c == '!' || c == ',' || c == ':' || c == '#' ||
               c == '{' || c == '}' || c == '[' || c == ']' || c == '<' ||
               c == '>' || c == '~' || c == '=' || c == '\n' || c == '\r';
    }

    private boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        int i = 0;
        int len = s.length();
        if (s.charAt(0) == '-' || s.charAt(0) == '+') {
            if (len == 1) return false;
            i = 1;
        }
        boolean hasDecimal = false;
        boolean hasExp = false;
        for (; i < len; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                continue;
            }
            if (c == '.' && !hasDecimal && !hasExp) {
                hasDecimal = true;
                continue;
            }
            if ((c == 'e' || c == 'E') && !hasExp && i < len - 1) {
                hasExp = true;
                char next = s.charAt(i + 1);
                if (next == '+' || next == '-') i++;
                continue;
            }
            return false;
        }
        return true;
    }
}
