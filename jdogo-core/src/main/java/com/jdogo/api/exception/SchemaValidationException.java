package com.jdogo.api.exception;

public class SchemaValidationException extends JDogoException {
    public SchemaValidationException(String message) {
        super(message);
    }

    public SchemaValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
