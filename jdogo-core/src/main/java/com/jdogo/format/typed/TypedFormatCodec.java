package com.jdogo.format.typed;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.exception.SecurityLimitExceededException;
import com.jdogo.core.codec.BuiltInCodecs;
import com.jdogo.core.codec.ReferenceTracker;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.doc.DocLimitException;
import com.jdogo.core.format.FormatCodec;
import com.jdogo.core.format.FormatCodecRegistry;
import com.jdogo.core.lexer.StringEscapeUtils;
import com.jdogo.core.reflect.ClassDescriptor;
import com.jdogo.core.reflect.ClassIntrospector;
import com.jdogo.core.reflect.PropertyDescriptor;
import com.jdogo.schema.FieldDefinition;
import com.jdogo.schema.FieldType;
import com.jdogo.schema.SchemaDefinition;
import com.jdogo.schema.SchemaInference;

import java.io.BufferedReader;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;

public class TypedFormatCodec implements FormatCodec {

    static {
        FormatCodecRegistry.register(new TypedFormatCodec());
    }

    @Override
    public FormatMode getMode() {
        return FormatMode.TYPED;
    }

    @Override
    public void encode(Object value, Writer writer, JDogoConfig config) throws Exception {
        if (value == null) {
            writer.write("!JDOGO/2 @mode TYPED\nnull");
            return;
        }

        // Generic trees: the document codec already preserves exact types, wrap it in the typed envelope.
        if (DocCodec.supports(value)) {
            writer.write("!JDOGO/2 @doc\n");
            writer.write(DocCodec.encode(value));
            return;
        }

        ReferenceTracker refTracker = new ReferenceTracker(config.isReferenceTracking());

        if (value instanceof Collection<?> coll) {
            encodeCollection(coll, writer, config, refTracker);
        } else if (value.getClass().isArray()) {
            int len = Array.getLength(value);
            List<Object> list = new ArrayList<>(len);
            for (int i = 0; i < len; i++) list.add(Array.get(value, i));
            encodeCollection(list, writer, config, refTracker);
        } else if (BuiltInCodecs.isScalar(value.getClass())) {
            FieldType ft = SchemaInference.resolveFieldType(value.getClass());
            writer.write("!JDOGO/2 @mode TYPED @type " + ft.name().toLowerCase() + "\n");
            writer.write(StringEscapeUtils.escape(BuiltInCodecs.formatScalar(value)));
        } else if (value instanceof Map<?, ?> map) {
            encodeMap(map, writer, config, refTracker);
        } else {
            encodeSingleObject(value, writer, config, refTracker);
        }
    }

    private void encodeCollection(Collection<?> coll, Writer writer, JDogoConfig config, ReferenceTracker refTracker) throws Exception {
        if (coll.isEmpty()) {
            writer.write("!JDOGO/2 @mode TYPED @list empty\n");
            return;
        }

        Object first = null;
        for (Object item : coll) {
            if (item != null) {
                first = item;
                break;
            }
        }

        if (first == null) {
            writer.write("!JDOGO/2 @mode TYPED @list nulls count=" + coll.size() + "\n");
            return;
        }

        Class<?> itemClass = first.getClass();
        if (BuiltInCodecs.isScalar(itemClass)) {
            FieldType ft = SchemaInference.resolveFieldType(itemClass);
            writer.write("!JDOGO/2 @mode TYPED @list " + ft.name().toLowerCase() + "\n[");
            int i = 0;
            for (Object item : coll) {
                if (i++ > 0) writer.write(",");
                writer.write(StringEscapeUtils.escape(BuiltInCodecs.formatScalar(item)));
            }
            writer.write("]");
            return;
        }

        if (first instanceof Map<?, ?>) {
            Map<String, FieldType> fieldTypes = new LinkedHashMap<>();
            for (Object item : coll) {
                if (item instanceof Map<?, ?> m) {
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        String k = String.valueOf(e.getKey());
                        if (!fieldTypes.containsKey(k) || fieldTypes.get(k) == FieldType.STRING) {
                            FieldType ft = e.getValue() != null ? SchemaInference.resolveFieldType(e.getValue().getClass()) : FieldType.STRING;
                            fieldTypes.put(k, ft);
                        }
                    }
                }
            }
            List<Map.Entry<String, FieldType>> entries = new ArrayList<>(fieldTypes.entrySet());
            writer.write("!JDOGO/2 @mode TYPED @schema dynamic_map @fields ");
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) writer.write("|");
                writer.write(entries.get(i).getKey() + ":" + entries.get(i).getValue().name().toLowerCase());
            }
            writer.write("\n");

            int rowIndex = 0;
            for (Object item : coll) {
                if (rowIndex++ > 0) writer.write("\n");
                if (item == null) {
                    writer.write("null");
                    continue;
                }
                if (item instanceof Map<?, ?> m) {
                    for (int i = 0; i < entries.size(); i++) {
                        if (i > 0) writer.write("|");
                        Object val = m.get(entries.get(i).getKey());
                        writeValue(val, writer, config, refTracker, 1);
                    }
                }
            }
            return;
        }

        SchemaDefinition schema = SchemaInference.infer(itemClass);
        ClassDescriptor desc = ClassIntrospector.describe(itemClass);
        List<PropertyDescriptor> props = desc.getProperties();

        // Write Typed Header
        writer.write("!JDOGO/2 @mode TYPED @schema " + schema.getId() + " @fields ");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write("|");
            PropertyDescriptor p = props.get(i);
            FieldType ft = SchemaInference.resolveFieldType(p.type());
            writer.write(p.name() + ":" + ft.name().toLowerCase());
        }
        writer.write("\n");

        // Write Rows
        int rowIndex = 0;
        for (Object item : coll) {
            if (rowIndex++ > 0) writer.write("\n");
            if (item == null) {
                writer.write("null");
                continue;
            }
            writeRow(item, props, writer, config, refTracker);
        }
    }

    private void encodeSingleObject(Object value, Writer writer, JDogoConfig config, ReferenceTracker refTracker) throws Exception {
        Class<?> clazz = value.getClass();
        SchemaDefinition schema = SchemaInference.infer(clazz);
        ClassDescriptor desc = ClassIntrospector.describe(clazz);
        List<PropertyDescriptor> props = desc.getProperties();

        writer.write("!JDOGO/2 @mode TYPED @schema " + schema.getId() + " @fields ");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write("|");
            PropertyDescriptor p = props.get(i);
            FieldType ft = SchemaInference.resolveFieldType(p.type());
            writer.write(p.name() + ":" + ft.name().toLowerCase());
        }
        writer.write("\n");

        writeRow(value, props, writer, config, refTracker);
    }

    private void writeRow(Object obj, List<PropertyDescriptor> props, Writer writer, JDogoConfig config, ReferenceTracker refTracker) throws Exception {
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write("|");
            PropertyDescriptor prop = props.get(i);
            Object val = prop.get(obj);
            writeValue(val, writer, config, refTracker, 1);
        }
    }

    private void writeValue(Object val, Writer writer, JDogoConfig config, ReferenceTracker refTracker, int depth) throws Exception {
        if (depth > config.getMaxDepth()) {
            throw new DocLimitException("Maximum depth exceeded: " + depth + " > " + config.getMaxDepth());
        }
        if (val == null) {
            writer.write("~");
            return;
        }

        if (refTracker.isEnabled()) {
            Integer existingId = refTracker.getId(val);
            if (existingId != null) {
                writer.write("@ref:" + existingId);
                return;
            }
            if (!BuiltInCodecs.isScalar(val.getClass())) {
                refTracker.register(val);
            }
        }

        if (BuiltInCodecs.isScalar(val.getClass())) {
            if (val instanceof String s && s.isEmpty() && depth > 1) {
                writer.write("\"\"");
            } else {
                String str = BuiltInCodecs.formatScalar(val);
                writer.write(StringEscapeUtils.escape(str));
            }
        } else if (val instanceof Collection<?> coll) {
            writer.write("[");
            int i = 0;
            for (Object item : coll) {
                if (i++ > 0) writer.write(",");
                writeValue(item, writer, config, refTracker, depth + 1);
            }
            writer.write("]");
        } else if (val.getClass().isArray()) {
            int len = Array.getLength(val);
            writer.write("[");
            for (int i = 0; i < len; i++) {
                if (i > 0) writer.write(",");
                writeValue(Array.get(val, i), writer, config, refTracker, depth + 1);
            }
            writer.write("]");
        } else if (val instanceof Map<?, ?> map) {
            encodeMap(map, writer, config, refTracker);
        } else {
            ClassDescriptor desc = ClassIntrospector.describe(val.getClass());
            writer.write("{");
            int i = 0;
            for (PropertyDescriptor prop : desc.getProperties()) {
                if (i++ > 0) writer.write(",");
                writer.write(prop.name());
                writer.write(":");
                writeValue(prop.get(val), writer, config, refTracker, depth + 1);
            }
            writer.write("}");
        }
    }

    private void encodeMap(Map<?, ?> map, Writer writer, JDogoConfig config, ReferenceTracker refTracker) throws Exception {
        writer.write("{");
        int i = 0;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (i++ > 0) writer.write(",");
            writer.write(StringEscapeUtils.escape(String.valueOf(entry.getKey())));
            writer.write("=");
            writeValue(entry.getValue(), writer, config, refTracker, 1);
        }
        writer.write("}");
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T decode(Reader reader, Class<T> type, Type genericType, JDogoConfig config) throws Exception {
        StringBuilder all = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        while ((n = reader.read(buf)) > 0) all.append(buf, 0, n);
        String text = all.toString();
        String docMarker = "!JDOGO/2 @doc\n";
        if (text.startsWith(docMarker)) {
            Object tree = DocCodec.decode(text.substring(docMarker.length()), config.getMaxDepth(), config.getMaxCollectionSize(), config.getMaxExpansion());
            return com.jdogo.core.doc.DocBinder.fromTree(tree, genericType != null ? genericType : type);
        }
        reader = new java.io.StringReader(text);
        BufferedReader br = (reader instanceof BufferedReader b) ? b : new BufferedReader(reader);
        String headerLine = br.readLine();
        if (headerLine == null || headerLine.isBlank()) return null;

        if (!headerLine.startsWith("!JDOGO/2")) {
            // Fallback or plain line
            return (T) BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(headerLine), type);
        }

        if (headerLine.contains("@list empty")) {
            if (List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)) return (T) new ArrayList<>();
            if (Set.class.isAssignableFrom(type)) return (T) new HashSet<>();
            if (type.isArray()) return (T) Array.newInstance(type.getComponentType(), 0);
        }

        if (headerLine.contains("@type ")) {
            String dataLine = br.readLine();
            return (T) BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(dataLine), type);
        }

        // Header format: !JDOGO/2 @mode TYPED @schema Schema#1 @fields id:uuid|name:str|...
        int fieldsIdx = headerLine.indexOf("@fields ");
        String[] fieldSpecs = (fieldsIdx != -1) ? headerLine.substring(fieldsIdx + 8).trim().split("\\|") : new String[0];
        String[] fieldNames = new String[fieldSpecs.length];
        for (int i = 0; i < fieldSpecs.length; i++) {
            int colon = fieldSpecs[i].indexOf(':');
            fieldNames[i] = (colon != -1) ? fieldSpecs[i].substring(0, colon) : fieldSpecs[i];
        }

        List<String> rows = new ArrayList<>();
        String line;
        while ((line = br.readLine()) != null) {
            if (!line.isBlank()) {
                if (rows.size() >= config.getMaxCollectionSize()) {
                    throw new SecurityLimitExceededException("Maximum collection size exceeded: " + config.getMaxCollectionSize());
                }
                rows.add(line);
            }
        }

        boolean isListExpected = List.class.isAssignableFrom(type) ||
                                Collection.class.isAssignableFrom(type) ||
                                type.isArray();

        if (type == Object.class) {
            isListExpected = rows.size() > 1;
        }

        Class<?> itemClass = resolveItemClass(type, genericType);

        if (isListExpected) {
            List<Object> resultList = new ArrayList<>();
            for (String row : rows) {
                resultList.add(parseRow(row, fieldNames, itemClass, config));
            }
            if (type.isArray()) {
                Object array = Array.newInstance(itemClass, resultList.size());
                for (int i = 0; i < resultList.size(); i++) {
                    Array.set(array, i, resultList.get(i));
                }
                return (T) array;
            }
            if (Set.class.isAssignableFrom(type)) {
                return (T) new HashSet<>(resultList);
            }
            return (T) resultList;
        } else {
            String row = rows.isEmpty() ? "" : rows.get(0);
            return (T) parseRow(row, fieldNames, type, config);
        }
    }

    private Object parseRow(String row, String[] fieldNames, Class<?> targetClass, JDogoConfig config) throws Exception {
        if (row.isBlank() || "null".equals(row)) return null;
        List<String> values = splitRow(row);

        if (targetClass == null || targetClass == Object.class || Map.class.isAssignableFrom(targetClass)) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < fieldNames.length && i < values.size(); i++) {
                String val = values.get(i);
                map.put(fieldNames[i], parseDynamicValue(val, config, 1));
            }
            return map;
        }

        ClassDescriptor desc = ClassIntrospector.describe(targetClass);

        if (desc.isRecord()) {
            Class<?>[] compTypes = desc.getRecordComponentTypes();
            Object[] args = new Object[compTypes.length];
            List<PropertyDescriptor> props = desc.getProperties();

            for (int i = 0; i < compTypes.length; i++) {
                String propName = props.get(i).name();
                int idx = findFieldIndex(fieldNames, propName);
                if (idx != -1 && idx < values.size()) {
                    args[i] = parseFieldValue(values.get(idx), compTypes[i], props.get(i).genericType(), config, 1);
                } else {
                    args[i] = defaultValue(compTypes[i]);
                }
            }
            return desc.newInstance(args);
        } else {
            Object instance = desc.newInstance();
            for (int i = 0; i < fieldNames.length && i < values.size(); i++) {
                String name = fieldNames[i];
                PropertyDescriptor prop = desc.getProperty(name);
                if (prop != null && prop.setter() != null) {
                    Object parsedVal = parseFieldValue(values.get(i), prop.type(), prop.genericType(), config, 1);
                    prop.set(instance, parsedVal);
                }
            }
            return instance;
        }
    }

    private Object parseDynamicValue(String raw, JDogoConfig config, int depth) throws Exception {
        if (depth > config.getMaxDepth()) {
            throw new DocLimitException("Maximum deserialization depth exceeded: " + depth + " > " + config.getMaxDepth());
        }
        if (raw == null || "~".equals(raw) || "null".equals(raw)) {
            return null;
        }
        if (raw.isEmpty() || "\"\"".equals(raw)) {
            return "";
        }
        if ("true".equalsIgnoreCase(raw)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(raw)) return Boolean.FALSE;

        if (raw.startsWith("[") && raw.endsWith("]")) {
            return parseList(raw, Object.class, null, config, depth + 1);
        }
        if (raw.startsWith("{") && raw.endsWith("}")) {
            return parseMap(raw, null, config, depth + 1);
        }

        try {
            if (raw.contains(".") || raw.contains("e") || raw.contains("E")) {
                return Double.parseDouble(raw);
            }
            long l = Long.parseLong(raw);
            if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
                return (int) l;
            }
            return l;
        } catch (NumberFormatException ignored) {
            return StringEscapeUtils.unescape(raw);
        }
    }

    private Object parseFieldValue(String raw, Class<?> type, Type genericType, JDogoConfig config, int depth) throws Exception {
        if (depth > config.getMaxDepth()) {
            throw new DocLimitException("Maximum deserialization depth exceeded: " + depth + " > " + config.getMaxDepth());
        }
        if (type == Object.class) {
            return parseDynamicValue(raw, config, depth);
        }
        if (raw == null || "~".equals(raw) || "null".equals(raw)) {
            return defaultValue(type);
        }
        if (raw.isEmpty() || "\"\"".equals(raw)) {
            if (type == String.class || type == Object.class) {
                return "";
            }
            return defaultValue(type);
        }

        if (Map.class.isAssignableFrom(type)) {
            return parseMap(raw, genericType, config, depth);
        }

        if (List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type) || type.isArray() || (type == Object.class && raw.startsWith("["))) {
            return parseList(raw, type, genericType, config, depth);
        }

        if (BuiltInCodecs.isScalar(type)) {
            return BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(raw), type);
        }

        if (raw.startsWith("{")) {
            return parseNestedObject(raw, type, config, depth);
        }

        return BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(raw), type);
    }

    private Object parseNestedObject(String raw, Class<?> type, JDogoConfig config, int depth) throws Exception {
        String inner = (raw.startsWith("{") && raw.endsWith("}"))
                ? raw.substring(1, raw.length() - 1)
                : (raw.startsWith("{") ? raw.substring(1) : raw);
        if (inner.isBlank()) return null;
        ClassDescriptor desc = ClassIntrospector.describe(type);

        Map<String, String> kv = new HashMap<>();
        for (String pair : splitNested(inner, ',')) {
            int colon = pair.indexOf(':');
            if (colon != -1) {
                kv.put(pair.substring(0, colon).trim(), pair.substring(colon + 1).trim());
            }
        }

        if (desc.isRecord()) {
            Class<?>[] compTypes = desc.getRecordComponentTypes();
            Object[] args = new Object[compTypes.length];
            List<PropertyDescriptor> props = desc.getProperties();
            for (int i = 0; i < compTypes.length; i++) {
                String valStr = kv.get(props.get(i).name());
                args[i] = valStr != null ? parseFieldValue(valStr, compTypes[i], props.get(i).genericType(), config, depth + 1) : defaultValue(compTypes[i]);
            }
            return desc.newInstance(args);
        } else {
            Object instance = desc.newInstance();
            for (Map.Entry<String, String> e : kv.entrySet()) {
                PropertyDescriptor prop = desc.getProperty(e.getKey());
                if (prop != null && prop.setter() != null) {
                    Object parsed = parseFieldValue(e.getValue(), prop.type(), prop.genericType(), config, depth + 1);
                    prop.set(instance, parsed);
                }
            }
            return instance;
        }
    }

    private Object parseList(String raw, Class<?> type, Type genericType, JDogoConfig config, int depth) throws Exception {
        String inner = (raw.startsWith("[") && raw.endsWith("]"))
                ? raw.substring(1, raw.length() - 1)
                : (raw.startsWith("[") ? raw.substring(1) : raw);
        if (inner.isBlank()) return new ArrayList<>();

        Class<?> itemClass = resolveItemClass(type, genericType);
        List<String> tokens = splitNested(inner, ',');
        List<Object> items = new ArrayList<>();
        for (String tok : tokens) {
            items.add(parseFieldValue(tok, itemClass, itemClass, config, depth + 1));
        }

        if (type.isArray()) {
            Object arr = Array.newInstance(itemClass, items.size());
            for (int i = 0; i < items.size(); i++) Array.set(arr, i, items.get(i));
            return arr;
        }
        if (Set.class.isAssignableFrom(type)) {
            return new HashSet<>(items);
        }
        return items;
    }

    private Map<Object, Object> parseMap(String raw, Type genericType, JDogoConfig config, int depth) throws Exception {
        String inner = (raw.startsWith("{") && raw.endsWith("}"))
                ? raw.substring(1, raw.length() - 1)
                : (raw.startsWith("{") ? raw.substring(1) : raw);
        Map<Object, Object> map = new LinkedHashMap<>();
        if (inner.isBlank()) return map;

        Class<?> keyClass = String.class;
        Class<?> valClass = Object.class;
        if (genericType instanceof ParameterizedType pt && pt.getActualTypeArguments().length == 2) {
            Type kType = pt.getActualTypeArguments()[0];
            Type vType = pt.getActualTypeArguments()[1];
            if (kType instanceof Class<?> kc) keyClass = kc;
            if (vType instanceof Class<?> vc) valClass = vc;
        }

        for (String pair : splitNested(inner, ',')) {
            int eq = pair.indexOf('=');
            if (eq != -1) {
                String kStr = pair.substring(0, eq).trim();
                String vStr = pair.substring(eq + 1).trim();
                Object key = BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(kStr), keyClass);
                Object val = parseFieldValue(vStr, valClass, valClass, config, depth + 1);
                map.put(key, val);
            }
        }
        return map;
    }

    private List<String> splitRow(String row) {
        List<String> list = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < row.length(); i++) {
            char c = row.charAt(i);
            if (c == '\\' && i + 1 < row.length()) {
                sb.append(c).append(row.charAt(i + 1));
                i++;
                continue;
            }
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;

            if (c == '|' && depth == 0) {
                list.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        list.add(sb.toString());
        return list;
    }

    private List<String> splitNested(String text, char delimiter) {
        List<String> list = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                sb.append(c).append(text.charAt(i + 1));
                i++;
                continue;
            }
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;

            if (c == delimiter && depth == 0) {
                list.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            list.add(sb.toString());
        }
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
