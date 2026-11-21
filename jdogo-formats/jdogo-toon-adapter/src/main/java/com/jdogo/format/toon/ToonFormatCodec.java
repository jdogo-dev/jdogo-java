package com.jdogo.format.toon;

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

public class ToonFormatCodec implements FormatCodec {

    static {
        FormatCodecRegistry.register(new ToonFormatCodec());
    }

    @Override
    public FormatMode getMode() {
        return FormatMode.TOON;
    }

    @Override
    public void encode(Object value, Writer writer, JDogoConfig config) throws Exception {
        if (value == null) {
            writer.write("null");
            return;
        }

        if (value instanceof Collection<?> coll) {
            encodeCollection(coll, writer, config);
        } else if (value.getClass().isArray()) {
            int len = Array.getLength(value);
            List<Object> list = new ArrayList<>(len);
            for (int i = 0; i < len; i++) list.add(Array.get(value, i));
            encodeCollection(list, writer, config);
        } else if (BuiltInCodecs.isScalar(value.getClass())) {
            writer.write(BuiltInCodecs.formatScalar(value));
        } else if (value instanceof Map<?, ?> map) {
            encodeMap(map, writer, config, "");
        } else {
            encodeObject(value, writer, config, "");
        }
    }

    private void encodeCollection(Collection<?> coll, Writer writer, JDogoConfig config) throws Exception {
        int count = coll.size();
        if (count == 0) {
            writer.write("[0]{}:");
            return;
        }

        Object first = null;
        for (Object item : coll) {
            if (item != null) {
                first = item;
                break;
            }
        }

        if (first == null || BuiltInCodecs.isScalar(first.getClass())) {
            writer.write("[" + count + "]: ");
            int i = 0;
            for (Object item : coll) {
                if (i++ > 0) writer.write(", ");
                writer.write(item == null ? "null" : BuiltInCodecs.formatScalar(item));
            }
            return;
        }

        if (first instanceof Map<?, ?> firstMap) {
            List<String> keys = new ArrayList<>();
            for (Object k : firstMap.keySet()) keys.add(String.valueOf(k));
            writer.write("[" + count + "]{");
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) writer.write(",");
                writer.write(keys.get(i));
            }
            writer.write("}:\n");

            int rowIndex = 0;
            for (Object item : coll) {
                if (rowIndex++ > 0) writer.write("\n");
                writer.write("  ");
                if (item == null) {
                    writer.write("null");
                    continue;
                }
                Map<?, ?> mapItem = (Map<?, ?>) item;
                for (int i = 0; i < keys.size(); i++) {
                    if (i > 0) writer.write(",");
                    Object val = mapItem.get(keys.get(i));
                    writer.write(formatToonValue(val));
                }
            }
            return;
        }

        ClassDescriptor desc = ClassIntrospector.describe(first.getClass());
        List<PropertyDescriptor> props = desc.getProperties();

        // TOON tabular header: [count]{field1,field2,...}:
        writer.write("[" + count + "]{");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write(",");
            writer.write(props.get(i).name());
        }
        writer.write("}:\n");

        // Rows
        int rowIndex = 0;
        for (Object item : coll) {
            if (rowIndex++ > 0) writer.write("\n");
            writer.write("  ");
            if (item == null) {
                writer.write("null");
                continue;
            }
            for (int i = 0; i < props.size(); i++) {
                if (i > 0) writer.write(",");
                Object val = props.get(i).get(item);
                writer.write(formatToonValue(val));
            }
        }
    }

    private void encodeObject(Object value, Writer writer, JDogoConfig config, String indent) throws Exception {
        ClassDescriptor desc = ClassIntrospector.describe(value.getClass());
        List<PropertyDescriptor> props = desc.getProperties();

        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write("\n");
            PropertyDescriptor prop = props.get(i);
            Object val = prop.get(value);
            writer.write(indent + prop.name() + ": " + formatToonValue(val));
        }
    }

    private void encodeMap(Map<?, ?> map, Writer writer, JDogoConfig config, String indent) {
        int i = 0;
        for (Map.Entry<?, ?> e : map.entrySet()) {
            try {
                if (i++ > 0) writer.write("\n");
                writer.write(indent + e.getKey() + ": " + formatToonValue(e.getValue()));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        }
    }

    private String formatToonValue(Object val) {
        if (val == null) return "null";
        if (BuiltInCodecs.isScalar(val.getClass())) {
            String str = BuiltInCodecs.formatScalar(val);
            if (str.contains(",") || str.contains(":") || str.contains("\n") || str.contains(" ") || str.contains("{") || str.contains("[")) {
                return "\"" + StringEscapeUtils.escape(str) + "\"";
            }
            return str;
        }
        if (val instanceof Collection<?> coll) {
            StringBuilder sb = new StringBuilder("[");
            int i = 0;
            for (Object item : coll) {
                if (i++ > 0) sb.append(",");
                sb.append(formatToonValue(item));
            }
            sb.append("]");
            return sb.toString();
        }
        return val.toString();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T decode(Reader reader, Class<T> type, Type genericType, JDogoConfig config) throws Exception {
        BufferedReader br = (reader instanceof BufferedReader b) ? b : new BufferedReader(reader);
        List<String> lines = new ArrayList<>();
        String l;
        while ((l = br.readLine()) != null) {
            lines.add(l);
        }
        if (lines.isEmpty()) return null;

        String first = lines.get(0).trim();
        if ("null".equals(first)) return null;

        if (BuiltInCodecs.isScalar(type)) {
            return (T) BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(first), type);
        }

        boolean isList = List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type) || type.isArray();
        Class<?> itemClass = resolveItemClass(type, genericType);

        if (first.startsWith("[") && first.contains("]{") && first.endsWith(":")) {
            // Tabular TOON: [count]{f1,f2}:
            int openBrace = first.indexOf('{');
            int closeBrace = first.indexOf('}');
            String[] fieldNames = first.substring(openBrace + 1, closeBrace).split(",");

            List<Object> resultList = new ArrayList<>();
            for (int i = 1; i < lines.size(); i++) {
                String row = lines.get(i).trim();
                if (!row.isBlank()) {
                    resultList.add(parseToonRow(row, fieldNames, itemClass));
                }
            }

            if (type.isArray()) {
                Object arr = Array.newInstance(itemClass, resultList.size());
                for (int i = 0; i < resultList.size(); i++) Array.set(arr, i, resultList.get(i));
                return (T) arr;
            }
            if (Set.class.isAssignableFrom(type)) return (T) new HashSet<>(resultList);
            return (T) resultList;
        }

        // Object representation: key: value lines
        Map<String, String> kv = new LinkedHashMap<>();
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon != -1) {
                kv.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
            }
        }

        ClassDescriptor desc = ClassIntrospector.describe(type);
        if (desc.isRecord()) {
            Class<?>[] compTypes = desc.getRecordComponentTypes();
            Object[] args = new Object[compTypes.length];
            List<PropertyDescriptor> props = desc.getProperties();
            for (int i = 0; i < compTypes.length; i++) {
                String valStr = kv.get(props.get(i).name());
                args[i] = valStr != null ? parseToonValue(valStr, compTypes[i]) : defaultValue(compTypes[i]);
            }
            return (T) desc.newInstance(args);
        } else {
            Object instance = desc.newInstance();
            for (Map.Entry<String, String> e : kv.entrySet()) {
                PropertyDescriptor prop = desc.getProperty(e.getKey());
                if (prop != null && prop.setter() != null) {
                    prop.set(instance, parseToonValue(e.getValue(), prop.type()));
                }
            }
            return (T) instance;
        }
    }

    private Object parseToonRow(String row, String[] fieldNames, Class<?> targetClass) throws Exception {
        List<String> values = splitToonRow(row);
        ClassDescriptor desc = ClassIntrospector.describe(targetClass);

        if (desc.isRecord()) {
            Class<?>[] compTypes = desc.getRecordComponentTypes();
            Object[] args = new Object[compTypes.length];
            List<PropertyDescriptor> props = desc.getProperties();
            for (int i = 0; i < compTypes.length; i++) {
                int idx = findFieldIndex(fieldNames, props.get(i).name());
                if (idx != -1 && idx < values.size()) {
                    args[i] = parseToonValue(values.get(idx), compTypes[i]);
                } else {
                    args[i] = defaultValue(compTypes[i]);
                }
            }
            return desc.newInstance(args);
        } else {
            Object instance = desc.newInstance();
            for (int i = 0; i < fieldNames.length && i < values.size(); i++) {
                PropertyDescriptor prop = desc.getProperty(fieldNames[i]);
                if (prop != null && prop.setter() != null) {
                    prop.set(instance, parseToonValue(values.get(i), prop.type()));
                }
            }
            return instance;
        }
    }

    private Object parseToonValue(String raw, Class<?> type) {
        if (raw == null || raw.isEmpty() || "null".equals(raw)) return defaultValue(type);
        if (raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        return BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(raw), type);
    }

    private List<String> splitToonRow(String row) {
        List<String> list = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < row.length(); i++) {
            char c = row.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                continue;
            }
            if (c == ',' && !inQuotes) {
                list.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        list.add(sb.toString().trim());
        return list;
    }

    private int findFieldIndex(String[] names, String propName) {
        for (int i = 0; i < names.length; i++) {
            if (names[i].equalsIgnoreCase(propName)) return i;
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
