package com.jdogo.stream;

import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.JDogoException;
import com.jdogo.api.exception.SecurityLimitExceededException;

/** Turns the codec's runtime errors into the {@link JDogoException} family, as {@code JDogo.decode} does. */
final class Errors {
    private Errors() {}

    private static boolean isLimit(Throwable t) {
        for (; t != null; t = t.getCause()) {
            if (t instanceof com.jdogo.core.doc.DocLimitException || t instanceof SecurityLimitExceededException) return true;
        }
        return false;
    }

    static RuntimeException reading(RuntimeException e) {
        if (e instanceof JDogoException || e instanceof java.io.UncheckedIOException
                || e instanceof java.util.NoSuchElementException) {
            return e;
        }
        String msg = String.valueOf(e.getMessage());
        if (isLimit(e)) {
            return new SecurityLimitExceededException(msg, e);
        }
        return new JDogoDeserializationException(msg, e);
    }
}
