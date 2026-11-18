package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class DocCodecRecordTest {

    public record UserRecord(int id, String name, double score, boolean active) {}

    public static class UserPojo {
        private int id;
        private String name;
        private double score;
        private boolean active;

        public UserPojo() {}

        public UserPojo(int id, String name, double score, boolean active) {
            this.id = id;
            this.name = name;
            this.score = score;
            this.active = active;
        }

        public int getId() { return id; }
        public void setId(int id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public double getScore() { return score; }
        public void setScore(double score) { this.score = score; }
        public boolean isActive() { return active; }
        public void setActive(boolean active) { this.active = active; }
    }

    @Test
    public void testRecordSerializationAndDeserialization() {
        DocCodec.Engine codec = DocCodec.builder().build();

        List<UserRecord> users = List.of(
            new UserRecord(1, "Alice", 98.5, true),
            new UserRecord(2, "Bob", 84.0, false),
            new UserRecord(3, "Charlie", 91.25, true)
        );

        // Test via static method
        String encodedStatic = DocCodec.encodeRecords(users);
        assertNotNull(encodedStatic);
        assertTrue(encodedStatic.startsWith("@"));

        // Test via Engine instance
        String encoded = codec.encodeRecords(users);
        assertEquals(encodedStatic, encoded);

        List<UserRecord> decoded = codec.decodeRecords(encoded, UserRecord.class);
        assertEquals(3, decoded.size());

        assertEquals(1, decoded.get(0).id());
        assertEquals("Alice", decoded.get(0).name());
        assertEquals(98.5, decoded.get(0).score(), 0.001);
        assertTrue(decoded.get(0).active());

        assertEquals(2, decoded.get(1).id());
        assertEquals("Bob", decoded.get(1).name());
        assertEquals(84.0, decoded.get(1).score(), 0.001);
        assertFalse(decoded.get(1).active());

        assertEquals(3, decoded.get(2).id());
        assertEquals("Charlie", decoded.get(2).name());
        assertEquals(91.25, decoded.get(2).score(), 0.001);
        assertTrue(decoded.get(2).active());
    }

    @Test
    public void testPojoSerializationAndDeserialization() {
        DocCodec.Engine codec = DocCodec.builder().build();

        List<UserPojo> users = List.of(
            new UserPojo(10, "DevA", 4.5, true),
            new UserPojo(20, "DevB", 3.8, false)
        );

        String encoded = codec.encodeRecords(users);
        assertNotNull(encoded);

        List<UserPojo> decoded = codec.decodeRecords(encoded, UserPojo.class);
        assertEquals(2, decoded.size());
        assertEquals(10, decoded.get(0).getId());
        assertEquals("DevA", decoded.get(0).getName());
        assertEquals(4.5, decoded.get(0).getScore(), 0.001);
        assertTrue(decoded.get(0).isActive());

        assertEquals(20, decoded.get(1).getId());
        assertEquals("DevB", decoded.get(1).getName());
        assertEquals(3.8, decoded.get(1).getScore(), 0.001);
        assertFalse(decoded.get(1).isActive());
    }
}
