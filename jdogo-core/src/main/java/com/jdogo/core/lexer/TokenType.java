package com.jdogo.core.lexer;

public enum TokenType {
    DIRECTIVE,      // !JDOGO/2
    ANNOTATION,     // @mode, @schema, etc.
    PIPE,           // |
    EXCLAMATION,    // !
    COMMA,          // ,
    COLON,          // :
    HASH,           // #
    LBRACE,         // {
    RBRACE,         // }
    LBRACKET,       // [
    RBRACKET,       // ]
    LANGLE,         // <
    RANGLE,         // >
    TILDE,          // ~
    PLUS,           // +
    EQUALS,         // =
    NEWLINE,        // \n
    STRING,         // raw string value
    NUMBER,         // numeric literal
    BOOLEAN,        // true / false
    NULL,           // null
    EOF
}
