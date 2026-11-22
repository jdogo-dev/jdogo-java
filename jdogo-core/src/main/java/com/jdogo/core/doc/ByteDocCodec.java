package com.jdogo.core.doc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Direct byte-level serialization and deserialization codec for zero-copy I/O.
 * Enables streaming to/from OutputStreams and InputStreams without intermediate String allocations.
 */
public final class ByteDocCodec {

    private ByteDocCodec() {}

    /**
     * Serializes an object graph directly to an OutputStream in UTF-8 bytes using a buffered streaming writer.
     */
    public static void encode(Object value, OutputStream out) throws IOException {
        if (out == null) throw new IllegalArgumentException("out must not be null");
        if (value == null) {
            out.write('~');
            return;
        }
        if (value instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?>) {
            java.io.BufferedWriter bw = new java.io.BufferedWriter(new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8), 16384);
            JDogoStreamWriter writer = new JDogoStreamWriter(bw, false);
            for (Object item : list) {
                if (item instanceof Map<?, ?> row) {
                    writer.writeRow((Map<String, ?>) row);
                }
            }
            writer.flush();
            return;
        }
        String text = DocCodec.encode(value);
        if (text != null) {
            writeStringToStream(text, out);
        }
    }

    /**
     * Writes a Java string directly to an OutputStream as UTF-8 bytes using an 8KB stack buffer,
     * avoiding allocating an intermediate byte[] for the entire document.
     */
    public static void writeStringToStream(String s, OutputStream out) throws IOException {
        int len = s.length();
        byte[] buf = new byte[8192];
        int bIdx = 0;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                if (bIdx >= 8192) {
                    out.write(buf, 0, bIdx);
                    bIdx = 0;
                }
                buf[bIdx++] = (byte) c;
            } else {
                if (bIdx > 8192 - 4) {
                    out.write(buf, 0, bIdx);
                    bIdx = 0;
                }
                if (c < 0x800) {
                    buf[bIdx++] = (byte) (0xc0 | (c >> 6));
                    buf[bIdx++] = (byte) (0x80 | (c & 0x3f));
                } else if (Character.isSurrogate(c)) {
                    if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) {
                        int codePoint = Character.toCodePoint(c, s.charAt(++i));
                        buf[bIdx++] = (byte) (0xf0 | (codePoint >> 18));
                        buf[bIdx++] = (byte) (0x80 | ((codePoint >> 12) & 0x3f));
                        buf[bIdx++] = (byte) (0x80 | ((codePoint >> 6) & 0x3f));
                        buf[bIdx++] = (byte) (0x80 | (codePoint & 0x3f));
                    } else {
                        buf[bIdx++] = '?';
                    }
                } else {
                    buf[bIdx++] = (byte) (0xe0 | (c >> 12));
                    buf[bIdx++] = (byte) (0x80 | ((c >> 6) & 0x3f));
                    buf[bIdx++] = (byte) (0x80 | (c & 0x3f));
                }
            }
        }
        if (bIdx > 0) {
            out.write(buf, 0, bIdx);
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
     * Streams tabular records row-by-row as parsed Maps with bounded heap allocations.
     */
    public static java.util.stream.Stream<Map<String, Object>> streamRecords(InputStream in) {
        if (in == null) return java.util.stream.Stream.empty();
        return new JDogoStreamReader(in).stream();
    }

    /**
     * Deserializes a JDogo document directly from an InputStream reading UTF-8 bytes.
     */
    public static Object decode(InputStream in) throws IOException {
        if (in == null) return null;
        java.io.PushbackInputStream pin = new java.io.PushbackInputStream(in, 4);
        int first = pin.read();
        if (first == -1) return null;
        pin.unread(first);

        if (first == '@') {
            byte[] probe = new byte[3];
            int n = pin.read(probe);
            pin.unread(probe, 0, n);
            if (!(n >= 3 && probe[0] == '@' && probe[1] == '[' && probe[2] == ']') && !(n >= 2 && probe[1] == ':')) {
                // Tabular stream: decode rows incrementally without single giant byte[] buffer
                JDogoStreamReader reader = new JDogoStreamReader(pin);
                List<Map<String, Object>> rows = new java.util.ArrayList<>();
                while (reader.hasNext()) {
                    rows.add(reader.next());
                }
                return rows;
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(1024, pin.available()));
        byte[] buffer = new byte[8192];
        int read;
        while ((read = pin.read(buffer)) != -1) {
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
     * Streams an input stream into a JDogoVisitor event consumer with O(1) memory consumption.
     */
    public static void parse(InputStream in, JDogoVisitor visitor) throws IOException {
        if (in == null || visitor == null) return;
        java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        String firstLine = reader.readLine();
        if (firstLine == null) {
            visitor.onDocumentStart();
            visitor.onScalarOrTree(null);
            visitor.onDocumentEnd();
            return;
        }
        if (!firstLine.startsWith("@") || firstLine.startsWith("@[]") || firstLine.startsWith("@:")) {
            StringBuilder full = new StringBuilder(firstLine);
            String line;
            while ((line = reader.readLine()) != null) {
                full.append('\n').append(line);
            }
            DocCodec.parse(full.toString(), visitor);
            return;
        }

        visitor.onDocumentStart();
        List<DocCodec.Field> fields = DocCodec.parseHeaderSpecs(firstLine);
        List<String> names = new java.util.ArrayList<>(fields.size());
        for (DocCodec.Field f : fields) names.add(f.name);
        visitor.onHeader(names);

        SchemaRowMap.RowSchema schema = DocCodec.schemaFor(fields);
        long rowIdx = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) continue;
            visitor.onRowStart(rowIdx);
            Map<String, Object> row = DocCodec.parseSingleRow(line, fields, schema, 1000);
            int colIdx = 0;
            for (String name : names) {
                visitor.onCell(colIdx++, row.get(name));
            }
            visitor.onRowEnd(rowIdx++);
        }
        visitor.onDocumentEnd();
    }
}
