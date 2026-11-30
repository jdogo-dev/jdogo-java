package com.jdogo.schema;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

public class SchemaTest {

    public record PersonRecord(UUID id, String name, int age, BigDecimal salary, Instant createdAt) {}

    public static class LegacyEntity {
        private Long entityId;
        private String description;
        private boolean active;

        public Long getEntityId() { return entityId; }
        public void setEntityId(Long entityId) { this.entityId = entityId; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isActive() { return active; }
        public void setActive(boolean active) { this.active = active; }
    }

    @Test
    public void testInferFromRecord() {
        SchemaDefinition schema = SchemaInference.infer(PersonRecord.class);
        assertNotNull(schema);
        assertEquals("PersonRecord", schema.getName());
        assertEquals(5, schema.fieldCount());

        assertEquals(FieldType.UUID, schema.getField("id").getType());
        assertEquals(FieldType.STRING, schema.getField("name").getType());
        assertEquals(FieldType.INT32, schema.getField("age").getType());
        assertEquals(FieldType.BIG_DECIMAL, schema.getField("salary").getType());
        assertEquals(FieldType.INSTANT, schema.getField("createdAt").getType());
        assertNotNull(schema.getFingerprint());
    }

    @Test
    public void testInferFromClass() {
        SchemaDefinition schema = SchemaInference.infer(LegacyEntity.class);
        assertNotNull(schema);
        assertEquals(3, schema.fieldCount());
        assertEquals(FieldType.INT64, schema.getField("entityId").getType());
        assertEquals(FieldType.STRING, schema.getField("description").getType());
        assertEquals(FieldType.BOOLEAN, schema.getField("active").getType());
    }

    @Test
    public void testRegistryAndFingerprintLookup() {
        SchemaRegistry registry = new InMemorySchemaRegistry();
        SchemaDefinition schema = SchemaInference.infer(PersonRecord.class);
        registry.register(schema);

        assertTrue(registry.findById(schema.getId()).isPresent());
        assertTrue(registry.findByFingerprint(schema.getFingerprint()).isPresent());
        assertEquals(schema, registry.findLatest("PersonRecord").orElse(null));
    }

    @Test
    public void testEvolutionBackwardCompatibilitySuccess() {
        SchemaDefinition v1 = SchemaDefinition.builder("Customer", 1)
                .addField("id", FieldType.INT64)
                .addField("name", FieldType.STRING)
                .build();

        SchemaDefinition v2 = SchemaDefinition.builder("Customer", 2)
                .addField("id", FieldType.INT64)
                .addField("name", FieldType.STRING)
                .addField(FieldDefinition.builder("email", FieldType.STRING).optional(true).build())
                .build();

        var res = SchemaEvolutionValidator.validate(v1, v2, SchemaEvolutionValidator.CompatibilityMode.BACKWARD);
        assertTrue(res.valid());
    }

    @Test
    public void testEvolutionBackwardCompatibilityFailureOnRequiredNewField() {
        SchemaDefinition v1 = SchemaDefinition.builder("Customer", 1)
                .addField("id", FieldType.INT64)
                .build();

        SchemaDefinition v2 = SchemaDefinition.builder("Customer", 2)
                .addField("id", FieldType.INT64)
                .addField(FieldDefinition.builder("mandatoryField", FieldType.STRING).optional(false).build())
                .build();

        var res = SchemaEvolutionValidator.validate(v1, v2, SchemaEvolutionValidator.CompatibilityMode.BACKWARD);
        assertFalse(res.valid());
        assertEquals(1, res.violations().size());
    }
}
