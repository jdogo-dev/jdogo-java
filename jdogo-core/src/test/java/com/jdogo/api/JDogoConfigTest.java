package com.jdogo.api;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

public class JDogoConfigTest {

    @Test
    public void testDefaultConfig() {
        JDogoConfig config = JDogoConfig.defaults();
        assertEquals(FormatMode.COMPACT, config.getFormatMode());
        assertFalse(config.isPrettyPrint());
        assertEquals(64, config.getMaxDepth());
        assertEquals(100_000, config.getMaxCollectionSize());
        assertEquals(50L * 1024 * 1024, config.getMaxPayloadBytes());
        assertTrue(config.isStrictTypeValidation());
    }

    @Test
    public void testCustomConfigBuilder() {
        JDogoConfig config = JDogoConfig.builder()
                .formatMode(FormatMode.TYPED)
                .prettyPrint(true)
                .maxDepth(32)
                .maxCollectionSize(500)
                .maxPayloadBytes(1024 * 1024)
                .referenceTracking(true)
                .strictTypeValidation(false)
                .preserveNullFields(true)
                .allowPolymorphicPrefix("org.example.")
                .build();

        assertEquals(FormatMode.TYPED, config.getFormatMode());
        assertTrue(config.isPrettyPrint());
        assertEquals(32, config.getMaxDepth());
        assertEquals(500, config.getMaxCollectionSize());
        assertEquals(1024 * 1024, config.getMaxPayloadBytes());
        assertTrue(config.isReferenceTracking());
        assertFalse(config.isStrictTypeValidation());
        assertTrue(config.isPreserveNullFields());
        assertTrue(config.getAllowedPolymorphicPrefixes().contains("org.example."));
    }
}
