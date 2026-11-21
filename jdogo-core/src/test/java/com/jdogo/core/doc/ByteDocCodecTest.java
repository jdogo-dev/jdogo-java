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
}
