package com.jdogo.schema;

import java.util.Optional;

public interface SchemaRegistry {

    void register(SchemaDefinition schema);

    Optional<SchemaDefinition> findById(String id);

    Optional<SchemaDefinition> findByFingerprint(String fingerprint);

    Optional<SchemaDefinition> findLatest(String schemaName);

    boolean contains(String id);

    void clear();
}
