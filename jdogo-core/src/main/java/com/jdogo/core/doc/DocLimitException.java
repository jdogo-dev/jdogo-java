package com.jdogo.core.doc;

/**
 * A safety limit of the document reader was exceeded: nesting depth, collection size, or the characters copied by
 * column constants, dictionaries, prefixes, suffixes and {@code ^} cells (spec 2.3.2 section 8). It is an
 * {@link IllegalArgumentException}, the reader's normal parse error, so existing handlers keep working; callers that
 * need to tell a limit from malformed input test for this type instead of reading the message.
 */
public class DocLimitException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    public DocLimitException(String message) {
        super(message);
    }
}
