package com.jdogo.api.exception;

public class SecurityLimitExceededException extends JDogoException {
    public SecurityLimitExceededException(String message) {
        super(message);
    }

    public SecurityLimitExceededException(String message, Throwable cause) {
        super(message, cause);
    }
}
