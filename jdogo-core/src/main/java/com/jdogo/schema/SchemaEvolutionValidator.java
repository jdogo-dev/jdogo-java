package com.jdogo.schema;

import java.util.ArrayList;
import java.util.List;

public final class SchemaEvolutionValidator {

    public enum CompatibilityMode {
        NONE,
        BACKWARD,
        FORWARD,
        FULL
    }

    public record ValidationResult(boolean valid, List<String> violations) {
        public static ValidationResult success() {
            return new ValidationResult(true, List.of());
        }

        public static ValidationResult failure(List<String> violations) {
            return new ValidationResult(false, List.copyOf(violations));
        }
    }

    private SchemaEvolutionValidator() {}

    public static ValidationResult validate(SchemaDefinition oldSchema, SchemaDefinition newSchema, CompatibilityMode mode) {
        if (mode == CompatibilityMode.NONE) {
            return ValidationResult.success();
        }

        List<String> violations = new ArrayList<>();

        if (mode == CompatibilityMode.BACKWARD || mode == CompatibilityMode.FULL) {
            // New schema can read data written by old schema:
            // - Any field deleted in newSchema is ok IF not required
            // - Any field added in newSchema MUST be optional or have a default value
            for (FieldDefinition newField : newSchema.getFields()) {
                FieldDefinition oldField = oldSchema.getField(newField.getName());
                if (oldField == null && !newField.isOptional() && newField.getDefaultValue() == null) {
                    violations.add("New required field '" + newField.getName() + "' added without default value breaks BACKWARD compatibility");
                }
                if (oldField != null && oldField.getType() != newField.getType()) {
                    violations.add("Type change on field '" + newField.getName() + "' from " + oldField.getType() + " to " + newField.getType() + " breaks BACKWARD compatibility");
                }
            }
        }

        if (mode == CompatibilityMode.FORWARD || mode == CompatibilityMode.FULL) {
            // Old schema can read data written by new schema:
            // - Any field deleted from oldSchema MUST have been optional in oldSchema
            for (FieldDefinition oldField : oldSchema.getFields()) {
                FieldDefinition newField = newSchema.getField(oldField.getName());
                if (newField == null && !oldField.isOptional()) {
                    violations.add("Required field '" + oldField.getName() + "' deleted in new schema breaks FORWARD compatibility");
                }
            }
        }

        return violations.isEmpty() ? ValidationResult.success() : ValidationResult.failure(violations);
    }
}
