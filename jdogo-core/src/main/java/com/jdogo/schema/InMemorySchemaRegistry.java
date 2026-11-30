package com.jdogo.schema;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemorySchemaRegistry implements SchemaRegistry {

    private final Map<String, SchemaDefinition> byId = new ConcurrentHashMap<>();
    private final Map<String, SchemaDefinition> byFingerprint = new ConcurrentHashMap<>();
    private final Map<String, SchemaDefinition> latestByName = new ConcurrentHashMap<>();

    @Override
    public void register(SchemaDefinition schema) {
        byId.put(schema.getId(), schema);
        byFingerprint.put(schema.getFingerprint(), schema);

        latestByName.compute(schema.getName(), (k, existing) -> {
            if (existing == null || schema.getVersion() >= existing.getVersion()) {
                return schema;
            }
            return existing;
        });
    }

    @Override
    public Optional<SchemaDefinition> findById(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public Optional<SchemaDefinition> findByFingerprint(String fingerprint) {
        return Optional.ofNullable(byFingerprint.get(fingerprint));
    }

    @Override
    public Optional<SchemaDefinition> findLatest(String schemaName) {
        return Optional.ofNullable(latestByName.get(schemaName));
    }

    @Override
    public boolean contains(String id) {
        return byId.containsKey(id);
    }

    @Override
    public void clear() {
        byId.clear();
        byFingerprint.clear();
        latestByName.clear();
    }
}
