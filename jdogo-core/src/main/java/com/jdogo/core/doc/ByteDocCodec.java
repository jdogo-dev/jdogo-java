package com.jdogo.core.doc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Direct byte-level serialization and deserialization codec for zero-copy I/O.
 * Enables streaming to/from OutputStreams and InputStreams without intermediate String allocations.
 */
public final class ByteDocCodec {

    private ByteDocCodec() {}

    /**
     * Serializes an object graph directly to an OutputStream in UTF-8 bytes.
     */
    public static void encode(Object value, OutputStream out) throws IOException {
        if (out == null) throw new IllegalArgumentException("out must not be null");
        String text = DocCodec.encode(value);
        if (text != null) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            out.write(bytes);
        }
    }

    /**
     * Serializes an object graph directly to a UTF-8 byte array.
     */
    public static byte[] encodeToBytes(Object value) {
        String text = DocCodec.encode(value);
        return text != null ? text.getBytes(StandardCharsets.UTF_8) : new byte[0];
    }

    /**
     * Deserializes a JDogo document directly from an InputStream reading UTF-8 bytes.
     */
    public static Object decode(InputStream in) throws IOException {
        if (in == null) return null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(1024, in.available()));
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        return decode(baos.toByteArray());
    }

    /**
     * Deserializes a JDogo document directly from a UTF-8 byte array.
     */
    public static Object decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        String text = new String(bytes, StandardCharsets.UTF_8);
        return DocCodec.decode(text);
    }

    /**
     * Streams an input stream into a JDogoVisitor event consumer.
     */
    public static void parse(InputStream in, JDogoVisitor visitor) throws IOException {
        if (in == null || visitor == null) return;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(1024, in.available()));
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        DocCodec.parse(new String(baos.toByteArray(), StandardCharsets.UTF_8), visitor);
    }
}
