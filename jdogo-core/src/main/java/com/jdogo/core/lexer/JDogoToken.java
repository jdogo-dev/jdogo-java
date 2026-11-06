package com.jdogo.core.lexer;

public record JDogoToken(TokenType type, String value, int line, int column) {

    public static JDogoToken of(TokenType type, String value, int line, int column) {
        return new JDogoToken(type, value, line, column);
    }

    public static JDogoToken eof(int line, int column) {
        return new JDogoToken(TokenType.EOF, "", line, column);
    }

    @Override
    public String toString() {
        return type + "(" + value + ")@" + line + ":" + column;
    }
}
