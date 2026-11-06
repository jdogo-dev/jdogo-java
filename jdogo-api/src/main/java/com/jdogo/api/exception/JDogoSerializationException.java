package com.jdogo.api.exception;

public class JDogoSerializationException extends JDogoException {
    public JDogoSerializationException(String message) {
        super(message);
    }

    public JDogoSerializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
