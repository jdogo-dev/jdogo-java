package com.jdogo.schema;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

public final class SchemaDefinition {

    private final String id;
    private final String name;
    private final int version;
    private final List<FieldDefinition> fields;
    private final Map<String, FieldDefinition> fieldMap;
    private final String fingerprint;

    public SchemaDefinition(String id, String name, int version, List<FieldDefinition> fields) {
        this.id = Objects.requireNonNull(id, "Schema id cannot be null");
        this.name = Objects.requireNonNull(name, "Schema name cannot be null");
        this.version = version;
        this.fields = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(fields, "Fields cannot be null")));

        Map<String, FieldDefinition> map = new LinkedHashMap<>();
        for (FieldDefinition f : this.fields) {
            map.put(f.getName(), f);
            if (f.getAlias() != null) {
                map.put(f.getAlias(), f);
            }
        }
        this.fieldMap = Collections.unmodifiableMap(map);
        this.fingerprint = computeFingerprint(name, version, this.fields);
    }

    public static Builder builder(String name, int version) {
        return new Builder(name, version);
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getVersion() {
        return version;
    }

    public List<FieldDefinition> getFields() {
        return fields;
    }

    public FieldDefinition getField(String nameOrAlias) {
        return fieldMap.get(nameOrAlias);
    }

    public FieldDefinition getField(int index) {
        return fields.get(index);
    }

    public int fieldCount() {
        return fields.size();
    }

    public String getFingerprint() {
        return fingerprint;
    }

    private static String computeFingerprint(String name, int version, List<FieldDefinition> fields) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            sb.append(name).append(":v").append(version).append("[");
            for (FieldDefinition f : fields) {
                sb.append(f.getName())
                  .append(":")
                  .append(f.getType().name())
                  .append(":")
                  .append(f.isOptional())
                  .append(";");
            }
            sb.append("]");
            byte[] hash = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) { // 16-hex char fingerprint
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SchemaDefinition that)) return false;
        return version == that.version &&
                Objects.equals(id, that.id) &&
                Objects.equals(name, that.name) &&
                Objects.equals(fields, that.fields);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, version, fields);
    }

    @Override
    public String toString() {
        return "SchemaDefinition{" + id + " v" + version + " [" + fingerprint + "]}";
    }

    public static final class Builder {
        private final String name;
        private final int version;
        private String id;
        private final List<FieldDefinition> fields = new ArrayList<>();

        public Builder(String name, int version) {
            this.name = name;
            this.version = version;
            this.id = name + "#" + version;
        }

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder addField(FieldDefinition field) {
            this.fields.add(field);
            return this;
        }

        public Builder addField(String name, FieldType type) {
            this.fields.add(FieldDefinition.builder(name, type).build());
            return this;
        }

        public SchemaDefinition build() {
            return new SchemaDefinition(id, name, version, fields);
        }
    }
}
