package com.jdogo.core.codec;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.*;
import java.util.*;

public final class BuiltInCodecs {

    private BuiltInCodecs() {}

    public static boolean isScalar(Class<?> type) {
        if (type == null) return false;
        if (type.isPrimitive()) return true;
        if (Number.class.isAssignableFrom(type)) return true;
        if (CharSequence.class.isAssignableFrom(type)) return true;
        if (type == Boolean.class || type == Character.class) return true;
        if (type == UUID.class) return true;
        if (type == Instant.class || type == LocalDate.class || type == LocalTime.class ||
            type == LocalDateTime.class || type == OffsetDateTime.class || type == ZonedDateTime.class ||
            type == Duration.class) return true;
        if (type == byte[].class) return true;
        if (type.isEnum()) return true;
        return false;
    }

    public static String formatScalar(Object value) {
        if (value == null) return "null";
        if (value instanceof byte[] bytes) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        }
        if (value instanceof BigDecimal bd) {
            return bd.toPlainString();
        }
        if (value instanceof Double d) {
            if (Double.isNaN(d)) return "NaN";
            if (Double.isInfinite(d)) return d > 0 ? "+Infinity" : "-Infinity";
            return d.toString();
        }
        if (value instanceof Float f) {
            if (Float.isNaN(f)) return "NaN";
            if (Float.isInfinite(f)) return f > 0 ? "+Infinity" : "-Infinity";
            return f.toString();
        }
        if (value instanceof Enum<?> e) {
            return e.name();
        }
        return value.toString();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object parseScalar(String text, Class<?> targetType) {
        if (text == null || "null".equals(text) || "~".equals(text)) {
            if (targetType.isPrimitive()) {
                return defaultPrimitive(targetType);
            }
            return null;
        }

        if (targetType == String.class || targetType == CharSequence.class) {
            return text;
        }
        if (targetType == int.class || targetType == Integer.class) {
            return Integer.parseInt(text);
        }
        if (targetType == long.class || targetType == Long.class) {
            return Long.parseLong(text);
        }
        if (targetType == boolean.class || targetType == Boolean.class) {
            return Boolean.parseBoolean(text);
        }
        if (targetType == double.class || targetType == Double.class) {
            if ("NaN".equalsIgnoreCase(text)) return Double.NaN;
            if ("+Infinity".equalsIgnoreCase(text) || "Infinity".equalsIgnoreCase(text)) return Double.POSITIVE_INFINITY;
            if ("-Infinity".equalsIgnoreCase(text)) return Double.NEGATIVE_INFINITY;
            return Double.parseDouble(text);
        }
        if (targetType == float.class || targetType == Float.class) {
            if ("NaN".equalsIgnoreCase(text)) return Float.NaN;
            if ("+Infinity".equalsIgnoreCase(text) || "Infinity".equalsIgnoreCase(text)) return Float.POSITIVE_INFINITY;
            if ("-Infinity".equalsIgnoreCase(text)) return Float.NEGATIVE_INFINITY;
            return Float.parseFloat(text);
        }
        if (targetType == byte.class || targetType == Byte.class) {
            return Byte.parseByte(text);
        }
        if (targetType == short.class || targetType == Short.class) {
            return Short.parseShort(text);
        }
        if (targetType == char.class || targetType == Character.class) {
            return text.isEmpty() ? '\0' : text.charAt(0);
        }
        if (targetType == BigDecimal.class) {
            return new BigDecimal(text);
        }
        if (targetType == BigInteger.class) {
            return new BigInteger(text);
        }
        if (targetType == UUID.class) {
            return UUID.fromString(text);
        }
        if (targetType == Instant.class) {
            return Instant.parse(text);
        }
        if (targetType == LocalDate.class) {
            return LocalDate.parse(text);
        }
        if (targetType == LocalTime.class) {
            return LocalTime.parse(text);
        }
        if (targetType == LocalDateTime.class) {
            return LocalDateTime.parse(text);
        }
        if (targetType == OffsetDateTime.class) {
            return OffsetDateTime.parse(text);
        }
        if (targetType == ZonedDateTime.class) {
            return ZonedDateTime.parse(text);
        }
        if (targetType == Duration.class) {
            return Duration.parse(text);
        }
        if (targetType == byte[].class) {
            return Base64.getUrlDecoder().decode(text);
        }
        if (targetType.isEnum()) {
            return Enum.valueOf((Class<Enum>) targetType, text);
        }

        return text;
    }

    private static Object defaultPrimitive(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0d;
        return null;
    }
}
