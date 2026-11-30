package com.jdogo.schema;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class SchemaInference {

    private static final Map<Class<?>, SchemaDefinition> CACHE = new ConcurrentHashMap<>();

    private SchemaInference() {}

    public static SchemaDefinition infer(Class<?> clazz) {
        return CACHE.computeIfAbsent(clazz, SchemaInference::doInfer);
    }

    private static SchemaDefinition doInfer(Class<?> clazz) {
        String schemaName = clazz.getSimpleName();
        List<FieldDefinition> fields = new ArrayList<>();

        if (clazz.isRecord()) {
            for (RecordComponent rc : clazz.getRecordComponents()) {
                FieldType ft = resolveFieldType(rc.getType());
                boolean optional = isOptionalType(rc.getType());
                fields.add(FieldDefinition.builder(rc.getName(), ft)
                        .optional(optional)
                        .targetJavaType(rc.getType())
                        .build());
            }
        } else {
            Class<?> current = clazz;
            List<Field> declaredFields = new ArrayList<>();
            while (current != null && current != Object.class) {
                for (Field f : current.getDeclaredFields()) {
                    int mods = f.getModifiers();
                    if (!Modifier.isStatic(mods) && !Modifier.isTransient(mods)) {
                        declaredFields.add(f);
                    }
                }
                current = current.getSuperclass();
            }

            for (Field f : declaredFields) {
                FieldType ft = resolveFieldType(f.getType());
                boolean optional = isOptionalType(f.getType());
                fields.add(FieldDefinition.builder(f.getName(), ft)
                        .optional(optional)
                        .targetJavaType(f.getType())
                        .build());
            }
        }

        return new SchemaDefinition(schemaName + "#1", schemaName, 1, fields);
    }

    public static FieldType resolveFieldType(Class<?> type) {
        if (type == byte.class || type == Byte.class) return FieldType.BYTE;
        if (type == short.class || type == Short.class) return FieldType.SHORT;
        if (type == int.class || type == Integer.class) return FieldType.INT32;
        if (type == long.class || type == Long.class) return FieldType.INT64;
        if (type == float.class || type == Float.class) return FieldType.FLOAT;
        if (type == double.class || type == Double.class) return FieldType.DOUBLE;
        if (type == boolean.class || type == Boolean.class) return FieldType.BOOLEAN;
        if (type == char.class || type == Character.class) return FieldType.CHAR;
        if (type == String.class) return FieldType.STRING;
        if (type == BigInteger.class) return FieldType.BIG_INTEGER;
        if (type == BigDecimal.class) return FieldType.BIG_DECIMAL;
        if (type == UUID.class) return FieldType.UUID;
        if (type == Instant.class) return FieldType.INSTANT;
        if (type == LocalDate.class) return FieldType.LOCAL_DATE;
        if (type == LocalTime.class) return FieldType.LOCAL_TIME;
        if (type == LocalDateTime.class) return FieldType.LOCAL_DATE_TIME;
        if (type == OffsetDateTime.class) return FieldType.OFFSET_DATE_TIME;
        if (type == ZonedDateTime.class) return FieldType.ZONED_DATE_TIME;
        if (type == Duration.class) return FieldType.DURATION;
        if (type == byte[].class) return FieldType.BYTES;
        if (type.isEnum()) return FieldType.ENUM;
        if (List.class.isAssignableFrom(type) || type.isArray()) return FieldType.LIST;
        if (Set.class.isAssignableFrom(type)) return FieldType.SET;
        if (Map.class.isAssignableFrom(type)) return FieldType.MAP;
        if (type.isRecord()) return FieldType.RECORD;
        return FieldType.OBJECT;
    }

    private static boolean isOptionalType(Class<?> type) {
        if (type.isPrimitive()) return false;
        if (type == Optional.class) return true;
        return true;
    }
}
