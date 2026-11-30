package com.jdogo.api.exception;

public class JDogoException extends RuntimeException {
    public JDogoException(String message) {
        super(message);
    }

    public JDogoException(String message, Throwable cause) {
        super(message, cause);
    }
}
