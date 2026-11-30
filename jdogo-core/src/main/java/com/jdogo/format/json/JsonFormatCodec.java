package com.jdogo.format.json;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.core.codec.BuiltInCodecs;
import com.jdogo.core.format.FormatCodec;
import com.jdogo.core.format.FormatCodecRegistry;
import com.jdogo.core.lexer.StringEscapeUtils;
import com.jdogo.core.reflect.ClassDescriptor;
import com.jdogo.core.reflect.ClassIntrospector;
import com.jdogo.core.reflect.PropertyDescriptor;

import java.io.BufferedReader;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;

public class JsonFormatCodec implements FormatCodec {

    static {
        FormatCodecRegistry.register(new JsonFormatCodec());
    }

    @Override
    public FormatMode getMode() {
        return FormatMode.JSON;
    }

    @Override
    public void encode(Object value, Writer writer, JDogoConfig config) throws Exception {
        if (value == null) {
            writer.write("null");
            return;
        }

        if (BuiltInCodecs.isScalar(value.getClass())) {
            writeScalarJson(value, writer);
        } else if (value instanceof Collection<?> coll) {
            writer.write("[");
            int i = 0;
            for (Object item : coll) {
                if (i++ > 0) writer.write(",");
                encode(item, writer, config);
            }
            writer.write("]");
        } else if (value.getClass().isArray()) {
            int len = Array.getLength(value);
            writer.write("[");
            for (int i = 0; i < len; i++) {
                if (i > 0) writer.write(",");
                encode(Array.get(value, i), writer, config);
            }
            writer.write("]");
        } else if (value instanceof Map<?, ?> map) {
            writer.write("{");
            int i = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (i++ > 0) writer.write(",");
                writer.write("\"");
                writer.write(escapeJson(String.valueOf(entry.getKey())));
                writer.write("\":");
                encode(entry.getValue(), writer, config);
            }
            writer.write("}");
        } else {
            ClassDescriptor desc = ClassIntrospector.describe(value.getClass());
            writer.write("{");
            int i = 0;
            for (PropertyDescriptor prop : desc.getProperties()) {
                Object val = prop.get(value);
                if (val == null && !config.isPreserveNullFields()) continue;
                if (i++ > 0) writer.write(",");
                writer.write("\"");
                writer.write(escapeJson(prop.name()));
                writer.write("\":");
                encode(val, writer, config);
            }
            writer.write("}");
        }
    }

    private void writeScalarJson(Object value, Writer writer) throws Exception {
        if (value instanceof Number || value instanceof Boolean) {
            writer.write(value.toString());
        } else {
            writer.write("\"");
            writer.write(escapeJson(BuiltInCodecs.formatScalar(value)));
            writer.write("\"");
        }
    }

    public static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 32 || c == 127) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T decode(Reader reader, Class<T> type, Type genericType, JDogoConfig config) throws Exception {
        BufferedReader br = (reader instanceof BufferedReader b) ? b : new BufferedReader(reader);
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line.trim());
        }
        String json = sb.toString().trim();
        if (json.isEmpty() || "null".equals(json)) return null;

        return (T) parseJsonValue(json, type, genericType);
    }

    private Object parseJsonValue(String json, Class<?> type, Type genericType) throws Exception {
        json = json.trim();
        if ("null".equals(json)) return defaultValue(type);

        if (json.startsWith("\"") && json.endsWith("\"")) {
            String unquoted = json.substring(1, json.length() - 1);
            return BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(unquoted), type);
        }

        if (BuiltInCodecs.isScalar(type)) {
            return BuiltInCodecs.parseScalar(json, type);
        }

        if (json.startsWith("[") && json.endsWith("]")) {
            return parseJsonArray(json, type, genericType);
        }

        if (json.startsWith("{") && json.endsWith("}")) {
            if (Map.class.isAssignableFrom(type)) {
                return parseJsonMap(json, genericType);
            } else {
                return parseJsonObject(json, type);
            }
        }

        return BuiltInCodecs.parseScalar(json, type);
    }

    private Object parseJsonObject(String json, Class<?> type) throws Exception {
        String inner = json.substring(1, json.length() - 1).trim();
        ClassDescriptor desc = ClassIntrospector.describe(type);
        Map<String, String> kv = parseJsonPairs(inner);

        if (desc.isRecord()) {
            Class<?>[] compTypes = desc.getRecordComponentTypes();
            Object[] args = new Object[compTypes.length];
            List<PropertyDescriptor> props = desc.getProperties();
            for (int i = 0; i < compTypes.length; i++) {
                String valStr = kv.get(props.get(i).name());
                args[i] = valStr != null ? parseJsonValue(valStr, compTypes[i], props.get(i).genericType()) : defaultValue(compTypes[i]);
            }
            return desc.newInstance(args);
        } else {
            Object instance = desc.newInstance();
            for (Map.Entry<String, String> e : kv.entrySet()) {
                PropertyDescriptor prop = desc.getProperty(e.getKey());
                if (prop != null && prop.setter() != null) {
                    Object parsed = parseJsonValue(e.getValue(), prop.type(), prop.genericType());
                    prop.set(instance, parsed);
                }
            }
            return instance;
        }
    }

    private Object parseJsonArray(String json, Class<?> type, Type genericType) throws Exception {
        String inner = json.substring(1, json.length() - 1).trim();
        List<String> items = splitJsonArrayElements(inner);
        Class<?> itemClass = resolveItemClass(type, genericType);

        List<Object> resultList = new ArrayList<>(items.size());
        for (String itemStr : items) {
            resultList.add(parseJsonValue(itemStr, itemClass, itemClass));
        }

        if (type.isArray()) {
            Object arr = Array.newInstance(itemClass, resultList.size());
            for (int i = 0; i < resultList.size(); i++) Array.set(arr, i, resultList.get(i));
            return arr;
        }
        if (Set.class.isAssignableFrom(type)) {
            return new HashSet<>(resultList);
        }
        return resultList;
    }

    private Map<Object, Object> parseJsonMap(String json, Type genericType) throws Exception {
        String inner = json.substring(1, json.length() - 1).trim();
        Map<Object, Object> map = new LinkedHashMap<>();
        Map<String, String> pairs = parseJsonPairs(inner);

        Class<?> keyClass = String.class;
        Class<?> valClass = Object.class;
        if (genericType instanceof ParameterizedType pt && pt.getActualTypeArguments().length == 2) {
            Type k = pt.getActualTypeArguments()[0];
            Type v = pt.getActualTypeArguments()[1];
            if (k instanceof Class<?> kc) keyClass = kc;
            if (v instanceof Class<?> vc) valClass = vc;
        }

        for (Map.Entry<String, String> e : pairs.entrySet()) {
            Object key = BuiltInCodecs.parseScalar(e.getKey(), keyClass);
            Object val = parseJsonValue(e.getValue(), valClass, valClass);
            map.put(key, val);
        }
        return map;
    }

    private Map<String, String> parseJsonPairs(String inner) {
        Map<String, String> map = new LinkedHashMap<>();
        if (inner.isBlank()) return map;

        List<String> tokens = splitJson(inner, ',');
        for (String tok : tokens) {
            int colon = findJsonColon(tok);
            if (colon != -1) {
                String k = tok.substring(0, colon).trim();
                if (k.startsWith("\"") && k.endsWith("\"")) k = k.substring(1, k.length() - 1);
                String v = tok.substring(colon + 1).trim();
                map.put(k, v);
            }
        }
        return map;
    }

    private List<String> splitJsonArrayElements(String inner) {
        if (inner.isBlank()) return List.of();
        return splitJson(inner, ',');
    }

    private List<String> splitJson(String text, char delimiter) {
        List<String> list = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int braceDepth = 0;
        int bracketDepth = 0;
        boolean inString = false;
        boolean escaped = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                sb.append(c);
                escaped = false;
                continue;
            }
            if (c == '\\') {
                sb.append(c);
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                sb.append(c);
                continue;
            }
            if (!inString) {
                if (c == '{') braceDepth++;
                else if (c == '}') braceDepth--;
                else if (c == '[') bracketDepth++;
                else if (c == ']') bracketDepth--;
                else if (c == delimiter && braceDepth == 0 && bracketDepth == 0) {
                    list.add(sb.toString().trim());
                    sb.setLength(0);
                    continue;
                }
            }
            sb.append(c);
        }
        if (sb.length() > 0) {
            list.add(sb.toString().trim());
        }
        return list;
    }

    private int findJsonColon(String text) {
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (!inString && c == ':') {
                return i;
            }
        }
        return -1;
    }

    private Class<?> resolveItemClass(Class<?> type, Type genericType) {
        if (type.isArray()) return type.getComponentType();
        if (genericType instanceof ParameterizedType pt && pt.getActualTypeArguments().length > 0) {
            Type arg = pt.getActualTypeArguments()[0];
            if (arg instanceof Class<?> c) return c;
        }
        return Object.class;
    }

    private Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
