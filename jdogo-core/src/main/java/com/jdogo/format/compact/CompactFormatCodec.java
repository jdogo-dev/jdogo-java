package com.jdogo.format.compact;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.exception.SecurityLimitExceededException;
import com.jdogo.core.codec.BuiltInCodecs;
import com.jdogo.core.doc.DocBinder;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.doc.DocLimitException;
import com.jdogo.core.codec.ReferenceTracker;
import com.jdogo.core.format.FormatCodec;
import com.jdogo.core.format.FormatCodecRegistry;
import com.jdogo.core.lexer.JDogoLexer;
import com.jdogo.core.lexer.JDogoToken;
import com.jdogo.core.lexer.StringEscapeUtils;
import com.jdogo.core.lexer.TokenType;
import com.jdogo.core.reflect.ClassDescriptor;
import com.jdogo.core.reflect.ClassIntrospector;
import com.jdogo.core.reflect.PropertyDescriptor;
import com.jdogo.schema.FieldDefinition;
import com.jdogo.schema.SchemaDefinition;
import com.jdogo.schema.SchemaInference;

import java.io.*;
import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;

public class CompactFormatCodec implements FormatCodec {

    static {
        FormatCodecRegistry.register(new CompactFormatCodec());
    }

    @Override
    public FormatMode getMode() {
        return FormatMode.COMPACT;
    }

    @Override
    public void encode(Object value, Writer writer, JDogoConfig config) throws Exception {
        if (value == null) {
            writer.write("null");
            return;
        }

        // Generic trees (Map / List / scalars) use the lossless schema-in-header document codec.
        // Encode optimistically: the document codec checks every value as it writes it and throws on
        // anything it does not support, so the separate DocCodec.supports() walk (a second full pass
        // over the tree, as costly as encoding itself) is only needed when that throws.
        String doc = tryDocEncode(value);
        if (doc != null) {
            writer.write(doc);
            return;
        }

        // Records, beans and collections of them: the same 2.x document, so every SDK reads it back exactly.
        // Reference tracking (shared and cyclic objects) needs the object codec, which writes the 1.x form.
        if (!config.isReferenceTracking()) {
            writer.write(DocCodec.encode(DocBinder.toTree(value, config.getMaxDepth())));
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
            writer.write(BuiltInCodecs.formatScalar(value));
        } else if (value instanceof Map<?, ?> map) {
            encodeMap(map, writer, config, refTracker);
        } else {
            encodeSingleObject(value, writer, config, refTracker);
        }
    }

    /** The document encoding, or null when the value holds something only the object codec can write. */
    private static String tryDocEncode(Object value) {
        if (!(value instanceof Map<?, ?> || value instanceof Collection<?> || value instanceof String
                || value instanceof Number || value instanceof Boolean || value.getClass().isArray())) {
            return null; // a POJO at the top: the object codec handles it
        }
        try {
            return DocCodec.encode(value);
        } catch (IllegalArgumentException | ClassCastException | StackOverflowError e) {
            return DocCodec.supports(value) ? rethrow(e) : null;
        }
    }

    private static String rethrow(Throwable e) {
        if (e instanceof RuntimeException re) throw re;
        throw (Error) e;
    }

    private void encodeCollection(Collection<?> coll, Writer writer, JDogoConfig config, ReferenceTracker refTracker) throws Exception {
        if (coll.isEmpty()) {
            writer.write("@empty[]");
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
            writer.write("@nulls[" + coll.size() + "]");
            return;
        }

        if (BuiltInCodecs.isScalar(first.getClass())) {
            writer.write("[");
            int i = 0;
            for (Object item : coll) {
                if (i++ > 0) writer.write(",");
                writer.write(StringEscapeUtils.escape(BuiltInCodecs.formatScalar(item)));
            }
            writer.write("]");
            return;
        }

        if (first instanceof Map<?, ?>) {
            Set<String> keys = new LinkedHashSet<>();
            for (Object item : coll) {
                if (item instanceof Map<?, ?> m) {
                    for (Object k : m.keySet()) {
                        keys.add(String.valueOf(k));
                    }
                }
            }
            List<String> keyList = new ArrayList<>(keys);
            writer.write("@");
            for (int i = 0; i < keyList.size(); i++) {
                if (i > 0) writer.write(",");
                writer.write(keyList.get(i));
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
                    for (int i = 0; i < keyList.size(); i++) {
                        if (i > 0) writer.write("|");
                        Object val = m.get(keyList.get(i));
                        writeValue(val, writer, config, refTracker, 1);
                    }
                }
            }
            return;
        }

        Class<?> itemClass = first.getClass();
        ClassDescriptor desc = ClassIntrospector.describe(itemClass);
        List<PropertyDescriptor> props = desc.getProperties();

        // Write Header
        writer.write("@");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write(",");
            writer.write(props.get(i).name());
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
        ClassDescriptor desc = ClassIntrospector.describe(value.getClass());
        List<PropertyDescriptor> props = desc.getProperties();

        // Write Header
        writer.write("@");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) writer.write(",");
            writer.write(props.get(i).name());
        }
        writer.write("\n");

        // Write Data Row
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
            // Nested object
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
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1); // byte-order mark

        if (isGenericTarget(type, genericType)) {
            if ((text.startsWith("@empty[]") || text.strip().equals("@")) && !Map.class.isAssignableFrom(type)) {
                // the 1.x empty list ('@empty[]', or a bare '@' header: spec 2.1 rule 10.3), read as a list as
                // Python and TypeScript do (fixtures/api_vectors.json#bare_header_v1)
                return (T) new ArrayList<>();
            }
            try {
                return (T) DocCodec.decode(text, config.getMaxDepth(), config.getMaxCollectionSize(), config.getMaxExpansion());
            } catch (Exception e) {
                // Only text carrying 1.x markers ('|' rows, {k=v}) goes to the 1.x reader; anything else that
                // does not parse is an error, never invented values.
                if (e instanceof DocLimitException || !DocCodec.looksV1(text)) throw e;
            }
        } else if (BuiltInCodecs.isScalar(type) && text.startsWith("\"")) {
            Object v = DocCodec.decode(text, config.getMaxDepth(), config.getMaxCollectionSize(), config.getMaxExpansion());
            return (T) BuiltInCodecs.parseScalar(String.valueOf(v), type);
        } else if (!BuiltInCodecs.isScalar(type) && !isLegacyPayload(text)) {
            // A 2.x document (from any SDK) bound to a record, bean or collection of them.
            Object tree;
            try {
                tree = DocCodec.decode(text, config.getMaxDepth(), config.getMaxCollectionSize(), config.getMaxExpansion());
            } catch (IllegalArgumentException e) {
                if (e instanceof DocLimitException || !DocCodec.looksV1(text)) throw e;
                tree = LEGACY; // not a 2.x document but 1.x text: read below
            }
            if (tree != LEGACY) {
                return DocBinder.fromTree(tree, genericType != null ? genericType : type);
            }
        }
        return decodeLegacy(new StringReader(text), type, genericType, config);
    }

    private static final Object LEGACY = new Object();

    private static boolean isGenericTarget(Class<?> type, Type genericType) {
        if (type == Object.class || Map.class.isAssignableFrom(type)) return true;
        if (List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)) {
            if (genericType instanceof ParameterizedType pt && pt.getActualTypeArguments().length > 0) {
                Type arg = pt.getActualTypeArguments()[0];
                return arg == Object.class || (arg instanceof ParameterizedType apt && Map.class.isAssignableFrom((Class<?>) apt.getRawType()))
                        || (arg instanceof Class<?> ac && Map.class.isAssignableFrom(ac));
            }
            return true;
        }
        return false;
    }

    private static boolean isLegacyPayload(String text) {
        return text.startsWith("@empty[]") || text.startsWith("@nulls[") || text.equals("null");
    }

    @SuppressWarnings("unchecked")
    private <T> T decodeLegacy(Reader reader, Class<T> type, Type genericType, JDogoConfig config) throws Exception {
        BufferedReader br = (reader instanceof BufferedReader b) ? b : new BufferedReader(reader);
        String firstLine = br.readLine();
        if (firstLine == null || firstLine.isBlank()) return null;
        firstLine = firstLine.trim();

        if ("null".equals(firstLine) || "~".equals(firstLine)) return null;

        if (BuiltInCodecs.isScalar(type)) {
            return (T) BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(firstLine), type);
        }

        if (firstLine.equals("@empty[]")) {
            if (List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)) {
                return (T) new ArrayList<>();
            }
            if (Set.class.isAssignableFrom(type)) {
                return (T) new HashSet<>();
            }
            if (type.isArray()) {
                return (T) Array.newInstance(type.getComponentType(), 0);
            }
        }

        boolean isListExpected = List.class.isAssignableFrom(type) ||
                                Collection.class.isAssignableFrom(type) ||
                                type.isArray();

        if (!firstLine.startsWith("@")) {
            // Single un-annotated row or scalar/map
            if (firstLine.startsWith("{") && (Map.class.isAssignableFrom(type) || type == Object.class)) {
                return (T) parseMap(firstLine, genericType, config, 1);
            }
            if (firstLine.startsWith("[") && (List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type) || type.isArray() || type == Object.class)) {
                return (T) parseList(firstLine, type, genericType, config, 1);
            }
            return (T) BuiltInCodecs.parseScalar(StringEscapeUtils.unescape(firstLine), type);
        }

        // Header: @id,name,active
        String[] fieldNames = firstLine.substring(1).split(",");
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
            // Single object expected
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
