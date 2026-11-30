package com.jdogo.schema;

import java.util.Objects;

public final class FieldDefinition {

    private final String name;
    private final FieldType type;
    private final boolean optional;
    private final String defaultValue;
    private final String alias;
    private final String nestedSchemaId;
    private final Class<?> targetJavaType;

    public FieldDefinition(String name, FieldType type, boolean optional, String defaultValue, String alias, String nestedSchemaId, Class<?> targetJavaType) {
        this.name = Objects.requireNonNull(name, "Field name cannot be null");
        this.type = Objects.requireNonNull(type, "Field type cannot be null");
        this.optional = optional;
        this.defaultValue = defaultValue;
        this.alias = alias;
        this.nestedSchemaId = nestedSchemaId;
        this.targetJavaType = targetJavaType;
    }

    public static Builder builder(String name, FieldType type) {
        return new Builder(name, type);
    }

    public String getName() {
        return name;
    }

    public FieldType getType() {
        return type;
    }

    public boolean isOptional() {
        return optional;
    }

    public String getDefaultValue() {
        return defaultValue;
    }

    public String getAlias() {
        return alias;
    }

    public String getNestedSchemaId() {
        return nestedSchemaId;
    }

    public Class<?> getTargetJavaType() {
        return targetJavaType;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FieldDefinition that)) return false;
        return optional == that.optional &&
                Objects.equals(name, that.name) &&
                type == that.type &&
                Objects.equals(defaultValue, that.defaultValue) &&
                Objects.equals(alias, that.alias) &&
                Objects.equals(nestedSchemaId, that.nestedSchemaId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, type, optional, defaultValue, alias, nestedSchemaId);
    }

    @Override
    public String toString() {
        return name + ":" + type.name().toLowerCase() + (optional ? "?" : "");
    }

    public static final class Builder {
        private final String name;
        private final FieldType type;
        private boolean optional = false;
        private String defaultValue;
        private String alias;
        private String nestedSchemaId;
        private Class<?> targetJavaType;

        public Builder(String name, FieldType type) {
            this.name = name;
            this.type = type;
        }

        public Builder optional(boolean optional) {
            this.optional = optional;
            return this;
        }

        public Builder defaultValue(String defaultValue) {
            this.defaultValue = defaultValue;
            return this;
        }

        public Builder alias(String alias) {
            this.alias = alias;
            return this;
        }

        public Builder nestedSchemaId(String nestedSchemaId) {
            this.nestedSchemaId = nestedSchemaId;
            return this;
        }

        public Builder targetJavaType(Class<?> targetJavaType) {
            this.targetJavaType = targetJavaType;
            return this;
        }

        public FieldDefinition build() {
            return new FieldDefinition(name, type, optional, defaultValue, alias, nestedSchemaId, targetJavaType);
        }
    }
}
