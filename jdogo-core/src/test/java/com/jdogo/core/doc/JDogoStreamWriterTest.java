package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class JDogoStreamWriterTest {

    @Test
    void testStreamingWriteAndRead() throws Exception {
        StringWriter sw = new StringWriter();
        try (JDogoStreamWriter writer = new JDogoStreamWriter(sw)) {
            writer.writeHeader("id", "name", "score", "active");
            writer.writeRow(Map.of("id", 1, "name", "Alice", "score", 95.5, "active", true));
            writer.writeRow(Map.of("id", 2, "name", "Bob", "score", 88.0, "active", false));
            writer.writeRow(Map.of("id", 3, "name", "Bob", "score", 88.0, "active", false)); // Repeat
        }

        String output = sw.toString();
        assertThat(output).startsWith("@id,name,score,active\n");
        assertThat(output).contains("^"); // Repeat notation

        // Verify with JDogoStreamReader
        List<Map<String, Object>> rows = new ArrayList<>();
        try (JDogoStreamReader reader = new JDogoStreamReader(new StringReader(output))) {
            while (reader.hasNext()) {
                rows.add(reader.next());
            }
        }

        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("name")).isEqualTo("Alice");
        assertThat(rows.get(1).get("name")).isEqualTo("Bob");
        assertThat(rows.get(2).get("name")).isEqualTo("Bob");
    }
}
