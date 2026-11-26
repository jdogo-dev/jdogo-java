package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class ByteDocCodecTest {

    @Test
    public void testDirectByteStreamRoundTrip() throws IOException {
        List<Map<String, Object>> dataset = List.of(
                Map.of("id", 1, "name", "Alice", "score", 95.5),
                Map.of("id", 2, "name", "Bob", "score", 88.0)
        );

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteDocCodec.encode(dataset, out);

        byte[] bytes = out.toByteArray();
        assertThat(bytes.length).isGreaterThan(0);

        String text = new String(bytes, StandardCharsets.UTF_8);
        assertThat(text).startsWith("@");

        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        Object decoded = ByteDocCodec.decode(in);

        assertThat(decoded).isInstanceOf(List.class);
        List<?> list = (List<?>) decoded;
        assertThat(list).hasSize(2);

        Map<?, ?> row0 = (Map<?, ?>) list.get(0);
        assertThat(row0.get("name")).isEqualTo("Alice");
    }

    @Test
    public void testDocCodecByteDelegates() throws IOException {
        byte[] bytes = DocCodec.encodeToBytes(Map.of("hello", "world"));
        assertThat(bytes).isNotNull();

        Object decoded = DocCodec.decode(bytes);
        assertThat(decoded).isEqualTo(Map.of("hello", "world"));
    }

    @Test
    public void testStreamRecords() throws IOException {
        String payload = "@id,name,score\n1,Alice,95.5\n2,Bob,88.0\n3,Charlie,92.0\n";
        ByteArrayInputStream in = new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8));
        List<Map<String, Object>> records = ByteDocCodec.streamRecords(in).toList();

        assertThat(records).hasSize(3);
        assertThat(records.get(0).get("name")).isEqualTo("Alice");
        assertThat(records.get(1).get("name")).isEqualTo("Bob");
        assertThat(records.get(2).get("name")).isEqualTo("Charlie");
    }

    @Test
    public void byteStreamsKeepEveryKeyAndEveryDocumentKind() throws IOException {
        // Rows with different keys, and a list mixing objects with other values: the older byte encoder took its
        // columns from the first row and skipped non-object items.
        Map<String, Object> second = new java.util.LinkedHashMap<>();
        second.put("id", 2);
        second.put("extra", "x");
        List<Object> mixed = new java.util.ArrayList<>(List.of(Map.of("id", 1), second, 5));
        Map<String, Object> single = new java.util.LinkedHashMap<>();
        single.put("a", 1);
        single.put("b", List.of(1, 2));
        for (int i = 0; i < 30; i++) single.put("f" + i, Map.of("x", "long value number " + i, "y", i)); // large enough for '@='
        Map<String, Object> keyed = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 5; i++) keyed.put("k" + i, Map.of("v", i, "w", "same"));
        for (Object value : List.of(mixed, List.of(Map.of("id", 1), second), single, keyed)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            DocCodec.encode(value, bo);
            assertThat(bo.toString(StandardCharsets.UTF_8)).isEqualTo(DocCodec.encode(value));
            if (value == single) assertThat(DocCodec.encode(value)).startsWith("@=");
            if (value == keyed) assertThat(DocCodec.encode(value)).startsWith("@{}");
            // '@=' and '@{}' documents used to be handed to the table-only stream reader, which rejects them.
            assertThat(DocCodec.decode(new ByteArrayInputStream(bo.toByteArray()))).isEqualTo(value);
        }
    }
}
