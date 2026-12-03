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

    @Test
    void testNestedStructuresAndFloatPreservation() throws Exception {
        StringWriter sw = new StringWriter();
        try (JDogoStreamWriter writer = new JDogoStreamWriter(sw)) {
            writer.writeHeader("id", "value", "meta", "tags");
            Map<String, Object> row1 = new LinkedHashMap<>();
            row1.put("id", 1);
            row1.put("value", 2.0); // Exact float/double
            row1.put("meta", Map.of("env", "prod", "cluster", "us-east"));
            row1.put("tags", List.of("alpha", "beta"));
            writer.writeRow(row1);

            Map<String, Object> row2 = new LinkedHashMap<>();
            row2.put("id", 2);
            row2.put("value", 3.14);
            row2.put("meta", Map.of("env", "staging"));
            row2.put("tags", List.of("gamma"));
            writer.writeRow(row2);
        }

        String output = sw.toString();
        // Crucial invariant: exactly 3 lines (1 header + 2 rows), no multi-line table corruption
        String[] lines = output.split("\n");
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).isEqualTo("@id,value,meta,tags");
        // A whole double is written as an integer, as in Python and TypeScript (spec 2.3 rule 5.2)
        assertThat(lines[1]).startsWith("1,2,");

        // Verify full roundtrip decoding via DocCodec without throwing
        Object decoded = DocCodec.decode(output);
        assertThat(decoded).isInstanceOf(List.class);
        List<?> list = (List<?>) decoded;
        assertThat(list).hasSize(2);
        Map<?, ?> m1 = (Map<?, ?>) list.get(0);
        assertThat(m1.get("id")).isEqualTo(1);
        assertThat(((Number) m1.get("value")).doubleValue()).isEqualTo(2.0);
    }

    @Test
    void testRleRepeatDisabled() throws Exception {
        StringWriter sw = new StringWriter();
        // rleRepeat = false
        try (JDogoStreamWriter writer = new JDogoStreamWriter(sw, false, false)) {
            writer.writeHeader("id", "status");
            writer.writeRow(Map.of("id", 1, "status", "ACTIVE"));
            writer.writeRow(Map.of("id", 2, "status", "ACTIVE"));
        }

        String output = sw.toString();
        assertThat(output).doesNotContain("^");
        assertThat(output).contains("1,ACTIVE\n2,ACTIVE");
    }

    @Test
    void writerUsesTheCodecCellRules() throws Exception {
        // The older writer wrote "007" unquoted (read back as 7), "null" unquoted, and keys with ',' unquoted.
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("a,b", "007"); r1.put("n", ""); r1.put("t", true); r1.put("x", "a\nb"); r1.put("k", 1.5);
        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("a,b", "007"); r2.put("n", "null"); r2.put("t", true); r2.put("x", "1e5"); r2.put("k", -0.0);
        rows.add(r1); rows.add(r2);
        StringWriter sw = new StringWriter();
        try (JDogoStreamWriter w = new JDogoStreamWriter(sw)) {
            w.writeHeader("a,b", "n", "t", "x", "k");
            for (Map<String, Object> r : rows) w.writeRow(r);
        }
        String wire = sw.toString();
        assertThat(wire.split("\n")[2]).startsWith("^,null".replace("null", "\"null\"")).contains(",true,");
        // -0.0 is written as 0 (spec rule 5.3 allows either; every SDK now writes 0), so it reads back as 0
        rows.get(1).put("k", 0);
        assertThat(DocCodec.decode(wire)).isEqualTo(rows);
        List<Map<String, Object>> read = new ArrayList<>();
        new JDogoStreamReader(new StringReader(wire)).forEachRemaining(read::add);
        assertThat(read).isEqualTo(rows);
    }

    @Test
    void writerRefusesRowsItCannotWrite() throws Exception {
        JDogoStreamWriter w = new JDogoStreamWriter(new StringWriter());
        w.writeHeader("a");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> w.writeRow(Map.of("a", 1, "b", 2)))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> w.writeRow(Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
