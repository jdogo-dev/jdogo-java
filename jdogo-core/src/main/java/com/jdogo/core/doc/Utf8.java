package com.jdogo.core.doc;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Strict UTF-8 for every place JDogo turns bytes into text. Invalid or overlong sequences fail instead of being
 * replaced with U+FFFD, so decoding never changes data silently.
 */
public final class Utf8 {

    private Utf8() {}

    private static CharsetDecoder strict() {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
    }

    /** The text of {@code bytes}; IllegalArgumentException if they are not valid UTF-8. */
    public static String decode(byte[] bytes) {
        // Fast path: the JDK's intrinsic decoder, which replaces bad input with U+FFFD. If no U+FFFD appears the
        // input was valid, so the strict decoder (about 3x slower) only runs on the rare text that holds one.
        String fast = new String(bytes, StandardCharsets.UTF_8);
        if (fast.indexOf('�') < 0) return fast;
        try {
            return strict().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Input is not valid UTF-8", e);
        }
    }

    /** A reader that fails with {@link java.nio.charset.MalformedInputException} on invalid UTF-8. */
    public static Reader reader(InputStream in) {
        return new InputStreamReader(in, strict());
    }
}
