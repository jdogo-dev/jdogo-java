package com.jdogo.schema.jdbc;

import com.jdogo.schema.FieldDefinition;
import com.jdogo.schema.FieldType;
import com.jdogo.schema.SchemaDefinition;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcSchemaRegistryTest {

    private JdbcSchemaRegistry registry;

    @BeforeEach
    void setUp() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:jdogo_test_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");

        registry = new JdbcSchemaRegistry(ds);
    }

    @Test
    @DisplayName("Registers and retrieves schema by ID from JDBC storage")
    void testRegisterAndFindById() {
        SchemaDefinition schema = SchemaDefinition.builder("Customer", 1)
                .addField("id", FieldType.INT64)
                .addField("email", FieldType.STRING)
                .addField("balance", FieldType.DOUBLE)
                .build();

        registry.register(schema);

        Optional<SchemaDefinition> loadedOpt = registry.findById(schema.getId());
        assertThat(loadedOpt).isPresent();
        SchemaDefinition loaded = loadedOpt.get();

        assertThat(loaded.getId()).isEqualTo(schema.getId());
        assertThat(loaded.getName()).isEqualTo("Customer");
        assertThat(loaded.getVersion()).isEqualTo(1);
        assertThat(loaded.getFields()).hasSize(3);
        assertThat(loaded.getField(0).getName()).isEqualTo("id");
        assertThat(loaded.getField(0).getType()).isEqualTo(FieldType.INT64);
        assertThat(loaded.getField(1).getName()).isEqualTo("email");
        assertThat(loaded.getField(2).getName()).isEqualTo("balance");
    }

    @Test
    @DisplayName("Finds schema by deterministic SHA-256 fingerprint")
    void testFindByFingerprint() {
        SchemaDefinition schema = SchemaDefinition.builder("Device", 2)
                .addField("mac", FieldType.STRING)
                .addField("battery", FieldType.INT32)
                .build();

        registry.register(schema);

        Optional<SchemaDefinition> found = registry.findByFingerprint(schema.getFingerprint());
        assertThat(found).isPresent();
        assertThat(found.get().getId()).isEqualTo(schema.getId());
    }

    @Test
    @DisplayName("Finds latest version among multiple registered schema versions")
    void testFindLatestVersion() {
        SchemaDefinition v1 = SchemaDefinition.builder("Order", 1)
                .addField("orderId", FieldType.UUID)
                .build();

        SchemaDefinition v2 = SchemaDefinition.builder("Order", 2)
                .addField("orderId", FieldType.UUID)
                .addField("amount", FieldType.DOUBLE)
                .build();

        registry.register(v1);
        registry.register(v2);

        Optional<SchemaDefinition> latest = registry.findLatest("Order");
        assertThat(latest).isPresent();
        assertThat(latest.get().getVersion()).isEqualTo(2);
        assertThat(latest.get().getFields()).hasSize(2);
    }

    @Test
    @DisplayName("Checks schema presence and clears all registered schemas")
    void testContainsAndClear() {
        SchemaDefinition schema = SchemaDefinition.builder("Metric", 1)
                .addField("cpu", FieldType.DOUBLE)
                .build();

        assertThat(registry.contains(schema.getId())).isFalse();
        registry.register(schema);
        assertThat(registry.contains(schema.getId())).isTrue();

        registry.clear();
        assertThat(registry.contains(schema.getId())).isFalse();
    }
}
