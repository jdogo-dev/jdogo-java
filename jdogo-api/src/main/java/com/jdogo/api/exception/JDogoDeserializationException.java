package com.jdogo.api.exception;

public class JDogoDeserializationException extends JDogoException {
    public JDogoDeserializationException(String message) {
        super(message);
    }

    public JDogoDeserializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
