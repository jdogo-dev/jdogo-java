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
}
