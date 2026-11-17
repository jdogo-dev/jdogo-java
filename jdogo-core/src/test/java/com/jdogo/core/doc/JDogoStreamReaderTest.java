package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JDogoStreamReaderTest {

    @Test
    void testBasicStreaming() {
        String doc = "@id,name,role,active\n" +
                "1,Alice,Engineer,true\n" +
                "2,Bob,Manager,false\n" +
                "3,Charlie,Engineer,true\n";

        List<Map<String, Object>> rows = new ArrayList<>();
        try (JDogoStreamReader reader = new JDogoStreamReader(new StringReader(doc))) {
            while (reader.hasNext()) {
                rows.add(reader.next());
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry("id", 1).containsEntry("name", "Alice").containsEntry("active", true);
        assertThat(rows.get(1)).containsEntry("id", 2).containsEntry("name", "Bob").containsEntry("active", false);
        assertThat(rows.get(2)).containsEntry("id", 3).containsEntry("name", "Charlie").containsEntry("role", "Engineer");
    }

    @Test
    void testStreamingWithRepeatSyntax() {
        String doc = "@id,dept,city,state\n" +
                "101,Engineering,Austin,TX\n" +
                "102,^,^,^\n" +
                "103,Marketing,Dallas,^\n" +
                "104,^,^,^\n";

        List<Map<String, Object>> rows = new ArrayList<>();
        try (JDogoStreamReader reader = new JDogoStreamReader(new StringReader(doc))) {
            for (Map<String, Object> r : reader) {
                rows.add(r);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        assertThat(rows).hasSize(4);
        assertThat(rows.get(1).get("dept")).isEqualTo("Engineering");
        assertThat(rows.get(1).get("city")).isEqualTo("Austin");
        assertThat(rows.get(1).get("state")).isEqualTo("TX");

        assertThat(rows.get(2).get("dept")).isEqualTo("Marketing");
        assertThat(rows.get(2).get("city")).isEqualTo("Dallas");
        assertThat(rows.get(2).get("state")).isEqualTo("TX");

        assertThat(rows.get(3).get("dept")).isEqualTo("Marketing");
        assertThat(rows.get(3).get("city")).isEqualTo("Dallas");
        assertThat(rows.get(3).get("state")).isEqualTo("TX");
    }

    @Test
    void testStreamSupport() {
        String doc = "@id,score\n" +
                "1,85\n" +
                "2,92\n" +
                "3,67\n" +
                "4,95\n";

        try (JDogoStreamReader reader = new JDogoStreamReader(new ByteArrayInputStream(doc.getBytes(StandardCharsets.UTF_8)))) {
            long highScores = reader.stream()
                    .filter(m -> ((Number) m.get("score")).intValue() >= 90)
                    .count();
            assertThat(highScores).isEqualTo(2);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void testSchemaRowMapContract() {
        String doc = "@id,name,opt\n" +
                "1,Alice,\n";

        try (JDogoStreamReader reader = new JDogoStreamReader(new StringReader(doc))) {
            Map<String, Object> row = reader.next();
            assertThat(row).isInstanceOf(SchemaRowMap.class);
            assertThat(row.containsKey("name")).isTrue();
            assertThat(row.containsKey("opt")).isFalse();
            assertThat(row.size()).isEqualTo(2);

            // Mutability test
            row.put("opt", "nowPresent");
            assertThat(row.get("opt")).isEqualTo("nowPresent");
            assertThat(row.containsKey("opt")).isTrue();
            assertThat(row.size()).isEqualTo(3);

            row.put("extraKey", 42);
            assertThat(row.get("extraKey")).isEqualTo(42);
            assertThat(row.size()).isEqualTo(4);

            row.remove("extraKey");
            assertThat(row.containsKey("extraKey")).isFalse();
            assertThat(row.size()).isEqualTo(3);

            row.remove("opt");
            assertThat(row.containsKey("opt")).isFalse();
            assertThat(row.size()).isEqualTo(2);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void testInvalidHeaderThrows() {
        String invalid = "id,name\n1,Alice\n";
        try (JDogoStreamReader reader = new JDogoStreamReader(new StringReader(invalid))) {
            assertThatThrownBy(reader::hasNext)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("expected '@...'");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
