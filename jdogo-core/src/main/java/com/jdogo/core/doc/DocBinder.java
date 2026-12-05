package com.jdogo.core.doc;

import com.jdogo.core.codec.BuiltInCodecs;
import com.jdogo.core.reflect.ClassDescriptor;
import com.jdogo.core.reflect.ClassIntrospector;
import com.jdogo.core.reflect.PropertyDescriptor;

import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Converts Java objects (records, beans, enums, dates, collections) to the plain tree the document codec
 * writes (maps, lists, strings, numbers, booleans, null), and binds such a tree back to a Java type.
 *
 * <p>This is what lets a Java service exchange the same 2.x documents as the Python and TypeScript SDKs:
 * {@code DocCodec.encode(DocBinder.toTree(order))} on one side, {@code jdogo.loads(text)} on the other.
 *
 * <p>Rules: records and beans become objects keyed by property name, in declaration order; enums are
 * written by name; {@code UUID}, {@code java.time} values and {@code Duration} by {@code toString()};
 * {@code byte[]} as URL-safe Base64 without padding; {@code Optional} as its value or null. When binding,
 * unknown keys are ignored and missing ones leave the default (null, 0 or false).
 */
public final class DocBinder {

    private static final int MAX_DEPTH = 256;

    private DocBinder() {}

    /** The plain tree for {@code value}. */
    public static Object toTree(Object value) {
        return toTree(value, MAX_DEPTH);
    }

    /** The plain tree for {@code value}, refusing objects nested deeper than {@code maxDepth} levels. */
    public static Object toTree(Object value, int maxDepth) {
        return toTree(value, 1, maxDepth);
    }

    private static Object toTree(Object v, int depth, int maxDepth) {
        if (depth > maxDepth && v != null && !isLeaf(v)) {
            throw new IllegalArgumentException("Maximum depth exceeded: " + depth + " > " + maxDepth
                    + " (a cycle?); JDogo documents hold trees");
        }
        if (v == null || v instanceof String || v instanceof Boolean) return v;
        if (v instanceof Number n) {
            return n instanceof java.util.concurrent.atomic.AtomicInteger || n instanceof java.util.concurrent.atomic.AtomicLong
                    ? n.longValue() : n;
        }
        if (v instanceof Character || v instanceof CharSequence) return v.toString();
        if (v instanceof Enum<?> e) return e.name();
        if (v instanceof UUID || v instanceof TemporalAccessor || v instanceof Duration) return v.toString();
        if (v instanceof byte[] bytes) return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        if (v instanceof Optional<?> o) return o.isPresent() ? toTree(o.get(), depth, maxDepth) : null;
        if (v instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                Object k = e.getKey();
                out.put(k instanceof Enum<?> en ? en.name() : String.valueOf(k), toTree(e.getValue(), depth + 1, maxDepth));
            }
            return out;
        }
        if (v instanceof Iterable<?> it) {
            List<Object> out = new ArrayList<>();
            for (Object item : it) out.add(toTree(item, depth + 1, maxDepth));
            return out;
        }
        if (v.getClass().isArray()) {
            int len = Array.getLength(v);
            List<Object> out = new ArrayList<>(len);
            for (int i = 0; i < len; i++) out.add(toTree(Array.get(v, i), depth + 1, maxDepth));
            return out;
        }
        ClassDescriptor d = ClassIntrospector.describe(v.getClass());
        Map<String, Object> out = new LinkedHashMap<>();
        for (PropertyDescriptor p : d.getProperties()) {
            try {
                out.put(p.name(), toTree(p.get(v), depth + 1, maxDepth));
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalArgumentException("Cannot read " + v.getClass().getSimpleName() + "." + p.name(), e);
            }
        }
        return out;
    }

    private static boolean isLeaf(Object v) {
        return v instanceof String || v instanceof Number || v instanceof Boolean || v instanceof Character
                || v instanceof CharSequence || v instanceof Enum<?> || v instanceof UUID
                || v instanceof TemporalAccessor || v instanceof Duration || v instanceof byte[];
    }

    /** Binds a tree from {@link DocCodec#decode(String)} to {@code type} (a class or a generic type). */
    @SuppressWarnings("unchecked")
    public static <T> T fromTree(Object tree, Type type) {
        return (T) bind(tree, type == null ? Object.class : type, "$");
    }

    private static Object bind(Object tree, Type type, String path) {
        Class<?> raw = rawClass(type);
        if (raw == Object.class) return tree;
        if (raw == Optional.class) {
            return Optional.ofNullable(bind(tree, typeArg(type, 0), path));
        }
        if (tree == null) return raw.isPrimitive() ? defaultPrimitive(raw) : null;
        try {
            if (raw == String.class || raw == CharSequence.class) {
                return tree instanceof String s ? s : scalarText(tree, raw, path);
            }
            if (raw.isPrimitive() || Number.class.isAssignableFrom(raw) || raw == Boolean.class) {
                return bindNumberOrBoolean(tree, raw, path);
            }
            if (BuiltInCodecs.isScalar(raw)) {
                return BuiltInCodecs.parseScalar(scalarText(tree, raw, path), raw);
            }
            if (Map.class.isAssignableFrom(raw)) {
                Map<?, ?> in = expect(tree, Map.class, raw, path);
                Map<Object, Object> out = SortedMap.class.isAssignableFrom(raw) ? new TreeMap<>() : new LinkedHashMap<>();
                Type kt = typeArg(type, 0), vt = typeArg(type, 1);
                for (Map.Entry<?, ?> e : in.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    Object key = rawClass(kt) == Object.class || rawClass(kt) == String.class ? k : bind(k, kt, path);
                    out.put(key, bind(e.getValue(), vt, path + "." + k));
                }
                return out;
            }
            if (Collection.class.isAssignableFrom(raw)) {
                List<?> in = expect(tree, List.class, raw, path);
                Collection<Object> out = SortedSet.class.isAssignableFrom(raw) ? new TreeSet<>()
                        : Set.class.isAssignableFrom(raw) ? new LinkedHashSet<>() : new ArrayList<>(in.size());
                Type et = typeArg(type, 0);
                for (int i = 0; i < in.size(); i++) out.add(bind(in.get(i), et, path + "[" + i + "]"));
                return out;
            }
            if (raw.isArray()) {
                List<?> in = expect(tree, List.class, raw, path);
                Type ct = type instanceof GenericArrayType g ? g.getGenericComponentType() : raw.getComponentType();
                Object arr = Array.newInstance(rawClass(ct), in.size());
                for (int i = 0; i < in.size(); i++) Array.set(arr, i, bind(in.get(i), ct, path + "[" + i + "]"));
                return arr;
            }
            return bindObject(expect(tree, Map.class, raw, path), raw, path);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot bind " + path + " to " + raw.getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    private static Object bindObject(Map<?, ?> in, Class<?> raw, String path) throws Exception {
        if (raw.isInterface() || java.lang.reflect.Modifier.isAbstract(raw.getModifiers())) {
            throw new IllegalArgumentException("Cannot bind " + path + " to " + raw.getSimpleName()
                    + ": it is abstract; bind to a concrete class");
        }
        ClassDescriptor d = ClassIntrospector.describe(raw);
        if (d.isRecord()) {
            List<PropertyDescriptor> props = d.getProperties();
            Object[] args = new Object[props.size()];
            for (int i = 0; i < args.length; i++) {
                PropertyDescriptor p = props.get(i);
                args[i] = bind(in.get(p.name()), p.genericType(), path + "." + p.name());
            }
            return d.newInstance(args);
        }
        CreatorBinding.Creator creator = CreatorBinding.find(raw);
        if (creator != null) return bindCreator(in, raw, creator, path);
        if (!CreatorBinding.hasNoArgConstructor(raw)) {
            throw new IllegalArgumentException("Cannot bind " + path + " to " + raw.getSimpleName()
                    + ": it has no no-argument constructor, and its constructor's parameter names are not in the class "
                    + "file. Compile with -parameters, make it a record, or (Kotlin) a data class");
        }
        Object target = d.newInstance();
        for (PropertyDescriptor p : d.getProperties()) {
            if (p.setter() != null && in.containsKey(p.name())) {
                p.set(target, bind(in.get(p.name()), p.genericType(), path + "." + p.name()));
            }
        }
        return target;
    }

    /** Kotlin data classes and immutable classes: arguments by parameter name; missing keys take the Kotlin default. */
    private static Object bindCreator(Map<?, ?> in, Class<?> raw, CreatorBinding.Creator c, String path) throws Exception {
        int n = c.names().length;
        Object[] args = new Object[n];
        int[] masks = new int[(n + 31) / 32];
        boolean missing = false;
        Class<?>[] rawTypes = c.ctor().getParameterTypes();
        for (int i = 0; i < n; i++) {
            String name = c.names()[i];
            if (in.containsKey(name)) {
                args[i] = bind(in.get(name), c.types()[i], path + "." + name);
            } else {
                args[i] = CreatorBinding.zero(rawTypes[i]);
                masks[i / 32] |= 1 << (i % 32);
                missing = true;
            }
        }
        try {
            if (missing && c.defaults() != null) {
                Object[] all = new Object[n + masks.length + 1];
                System.arraycopy(args, 0, all, 0, n);
                for (int m = 0; m < masks.length; m++) all[n + m] = masks[m];
                return c.defaults().newInstance(all);
            }
            return c.ctor().newInstance(args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable t = e.getCause();
            // Kotlin checks non-null parameters: a missing or null value for one is reported by name
            throw new IllegalArgumentException("Cannot bind " + path + " to " + raw.getSimpleName() + ": "
                    + (t != null ? t.getMessage() : e.getMessage()), t != null ? t : e);
        }
    }

    private static Object bindNumberOrBoolean(Object tree, Class<?> raw, String path) {
        Class<?> t = boxed(raw);
        if (t == Boolean.class) {
            if (tree instanceof Boolean b) return b;
            throw mismatch(tree, raw, path);
        }
        if (!(tree instanceof Number n)) {
            if (tree instanceof String s) { // "12" into an int field
                try {
                    return BuiltInCodecs.parseScalar(s, raw);
                } catch (NumberFormatException e) {
                    throw mismatch(tree, raw, path);
                }
            }
            throw mismatch(tree, raw, path);
        }
        if (t == Integer.class) return Math.toIntExact(exactLong(n, path));
        if (t == Long.class) return exactLong(n, path);
        if (t == Short.class) return (short) Math.toIntExact(exactLong(n, path));
        if (t == Byte.class) return (byte) Math.toIntExact(exactLong(n, path));
        if (t == Double.class) return n.doubleValue();
        if (t == Float.class) return n.floatValue();
        if (t == BigDecimal.class) return n instanceof BigDecimal bd ? bd : new BigDecimal(n.toString());
        if (t == BigInteger.class) return n instanceof BigInteger bi ? bi : new BigDecimal(n.toString()).toBigIntegerExact();
        if (t == Character.class) throw mismatch(tree, raw, path);
        return n;
    }

    private static long exactLong(Number n, String path) {
        if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) return n.longValue();
        try {
            return new BigDecimal(n.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("Cannot bind " + path + ": " + n + " is not a whole number in range");
        }
    }

    private static String scalarText(Object tree, Class<?> raw, String path) {
        if (tree instanceof String || tree instanceof Number || tree instanceof Boolean) return tree.toString();
        throw mismatch(tree, raw, path);
    }

    @SuppressWarnings("unchecked")
    private static <C> C expect(Object tree, Class<C> kind, Class<?> raw, String path) {
        if (kind.isInstance(tree)) return (C) tree;
        throw mismatch(tree, raw, path);
    }

    private static IllegalArgumentException mismatch(Object tree, Class<?> raw, String path) {
        String got = tree instanceof Map ? "an object" : tree instanceof List ? "a list"
                : tree instanceof String ? "a string" : tree instanceof Number ? "a number"
                : tree instanceof Boolean ? "a boolean" : String.valueOf(tree);
        return new IllegalArgumentException("Cannot bind " + path + " to " + raw.getSimpleName() + ": found " + got);
    }

    private static Class<?> rawClass(Type t) {
        if (t instanceof Class<?> c) return c;
        if (t instanceof ParameterizedType p) return (Class<?>) p.getRawType();
        if (t instanceof GenericArrayType g) return Array.newInstance(rawClass(g.getGenericComponentType()), 0).getClass();
        if (t instanceof WildcardType w) return rawClass(w.getUpperBounds()[0]);
        return Object.class; // type variables
    }

    private static Type typeArg(Type t, int i) {
        if (t instanceof ParameterizedType p && p.getActualTypeArguments().length > i) return p.getActualTypeArguments()[i];
        return Object.class;
    }

    private static Class<?> boxed(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == boolean.class) return Boolean.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        return Character.class;
    }

    private static Object defaultPrimitive(Class<?> c) {
        if (c == boolean.class) return false;
        if (c == char.class) return '\0';
        if (c == long.class) return 0L;
        if (c == double.class) return 0d;
        if (c == float.class) return 0f;
        if (c == short.class) return (short) 0;
        if (c == byte.class) return (byte) 0;
        return 0;
    }
}
