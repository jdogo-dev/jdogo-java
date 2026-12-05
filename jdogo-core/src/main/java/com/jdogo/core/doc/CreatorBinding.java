package com.jdogo.core.doc;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Binds classes that have no no-argument constructor through their constructor: Kotlin data classes and
 * immutable Java classes. The parameter names come from the class file when it was compiled with
 * {@code -parameters} (Java) or {@code -java-parameters} (Kotlin); for other Kotlin classes, from the backing
 * fields, which the Kotlin compiler writes in primary-constructor order (each field's type is checked against
 * its parameter). Missing keys use the Kotlin default values through the compiler's synthetic defaults
 * constructor when there is one, else null or zero. No kotlin-reflect needed.
 */
final class CreatorBinding {

    record Creator(Constructor<?> ctor, String[] names, Type[] types, Constructor<?> defaults) {}

    private static final Map<Class<?>, Object> CACHE = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();

    private CreatorBinding() {}

    /** The creator for {@code raw}, or null when it has a no-argument constructor or its names cannot be known. */
    static Creator find(Class<?> raw) {
        Object c = CACHE.computeIfAbsent(raw, CreatorBinding::inspect);
        return c == NONE ? null : (Creator) c;
    }

    static boolean hasNoArgConstructor(Class<?> raw) {
        for (Constructor<?> c : raw.getDeclaredConstructors()) {
            if (c.getParameterCount() == 0 && !c.isSynthetic()) return true;
        }
        return false;
    }

    private static Object inspect(Class<?> raw) {
        if (hasNoArgConstructor(raw)) return NONE;
        Constructor<?> best = null;
        for (Constructor<?> c : raw.getDeclaredConstructors()) {
            if (c.isSynthetic() || c.getParameterCount() == 0 || isDefaultsConstructor(c)) continue;
            if (best == null || c.getParameterCount() > best.getParameterCount()
                    || (c.getParameterCount() == best.getParameterCount() && Modifier.isPublic(c.getModifiers()))) {
                best = c;
            }
        }
        if (best == null) return NONE;
        String[] names = names(raw, best);
        if (names == null) return NONE;
        best.setAccessible(true);
        Constructor<?> defaults = defaultsConstructor(raw, best);
        if (defaults != null) defaults.setAccessible(true);
        return new Creator(best, names, best.getGenericParameterTypes(), defaults);
    }

    private static String[] names(Class<?> raw, Constructor<?> ctor) {
        Parameter[] ps = ctor.getParameters();
        boolean present = true;
        for (Parameter p : ps) present &= p.isNamePresent();
        String[] out = new String[ps.length];
        if (present) {
            for (int i = 0; i < ps.length; i++) out[i] = ps[i].getName();
            return out;
        }
        if (!isKotlin(raw)) return null;
        List<Field> fields = new ArrayList<>();
        for (Field f : raw.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) fields.add(f);
        }
        if (fields.size() < ps.length) return null;
        Class<?>[] types = ctor.getParameterTypes();
        for (int i = 0; i < ps.length; i++) {
            if (fields.get(i).getType() != types[i]) return null; // not in constructor order: do not guess
            out[i] = fields.get(i).getName();
        }
        return out;
    }

    private static boolean isKotlin(Class<?> raw) {
        for (var a : raw.getDeclaredAnnotations()) {
            if (a.annotationType().getName().equals("kotlin.Metadata")) return true;
        }
        return false;
    }

    private static boolean isDefaultsConstructor(Constructor<?> c) {
        Class<?>[] t = c.getParameterTypes();
        return t.length >= 2 && t[t.length - 1].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker");
    }

    /** Kotlin's synthetic constructor for default values: the parameters, then one int mask per 32, then a marker. */
    private static Constructor<?> defaultsConstructor(Class<?> raw, Constructor<?> primary) {
        int n = primary.getParameterCount();
        int masks = (n + 31) / 32;
        for (Constructor<?> c : raw.getDeclaredConstructors()) {
            if (!isDefaultsConstructor(c) || c.getParameterCount() != n + masks + 1) continue;
            Class<?>[] t = c.getParameterTypes();
            boolean same = true;
            for (int i = 0; i < n; i++) same &= t[i] == primary.getParameterTypes()[i];
            for (int i = n; i < n + masks; i++) same &= t[i] == int.class;
            if (same) return c;
        }
        return null;
    }

    static Object zero(Class<?> t) {
        if (!t.isPrimitive()) return null;
        if (t == boolean.class) return false;
        if (t == char.class) return '\0';
        if (t == long.class) return 0L;
        if (t == float.class) return 0f;
        if (t == double.class) return 0d;
        if (t == byte.class) return (byte) 0;
        if (t == short.class) return (short) 0;
        return 0;
    }
}
