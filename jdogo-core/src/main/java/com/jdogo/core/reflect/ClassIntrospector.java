package com.jdogo.core.reflect;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class ClassIntrospector {

    private static final Map<Class<?>, ClassDescriptor> CACHE = new ConcurrentHashMap<>();
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();

    private ClassIntrospector() {}

    public static ClassDescriptor describe(Class<?> clazz) {
        return CACHE.computeIfAbsent(clazz, ClassIntrospector::inspect);
    }

    private static ClassDescriptor inspect(Class<?> clazz) {
        try {
            if (clazz.isRecord()) {
                return inspectRecord(clazz);
            } else {
                return inspectClass(clazz);
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to introspect class: " + clazz.getName(), e);
        }
    }

    private static ClassDescriptor inspectRecord(Class<?> clazz) throws Exception {
        RecordComponent[] components = clazz.getRecordComponents();
        Class<?>[] paramTypes = new Class<?>[components.length];
        List<PropertyDescriptor> properties = new ArrayList<>();

        for (int i = 0; i < components.length; i++) {
            RecordComponent rc = components[i];
            paramTypes[i] = rc.getType();
            Method getterMethod = rc.getAccessor();
            getterMethod.setAccessible(true);
            MethodHandle getter = LOOKUP.unreflect(getterMethod);

            properties.add(new PropertyDescriptor(rc.getName(), rc.getType(), rc.getGenericType(), getter, null));
        }

        Constructor<?> canonicalConstructor = clazz.getDeclaredConstructor(paramTypes);
        canonicalConstructor.setAccessible(true);
        MethodHandle constructorHandle = LOOKUP.unreflectConstructor(canonicalConstructor);

        return new ClassDescriptor(clazz, true, constructorHandle, properties, paramTypes);
    }

    private static ClassDescriptor inspectClass(Class<?> clazz) throws Exception {
        MethodHandle constructorHandle = null;
        try {
            Constructor<?> ctor = clazz.getDeclaredConstructor();
            ctor.setAccessible(true);
            constructorHandle = LOOKUP.unreflectConstructor(ctor);
        } catch (NoSuchMethodException ignored) {
            // Might be an interface, abstract class, or constructor with args
        }

        Map<String, Method> getters = new HashMap<>();
        Map<String, Method> setters = new HashMap<>();

        for (Method m : clazz.getMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            String name = m.getName();
            if (name.startsWith("get") && name.length() > 3 && m.getParameterCount() == 0) {
                String prop = Character.toLowerCase(name.charAt(3)) + name.substring(4);
                getters.put(prop, m);
            } else if (name.startsWith("is") && name.length() > 2 && m.getParameterCount() == 0 && (m.getReturnType() == boolean.class || m.getReturnType() == Boolean.class)) {
                String prop = Character.toLowerCase(name.charAt(2)) + name.substring(3);
                getters.put(prop, m);
            } else if (name.startsWith("set") && name.length() > 3 && m.getParameterCount() == 1) {
                String prop = Character.toLowerCase(name.charAt(3)) + name.substring(4);
                setters.put(prop, m);
            }
        }

        List<PropertyDescriptor> properties = new ArrayList<>();
        Set<String> seenProperties = new HashSet<>();

        // Introspect declared non-static fields across class hierarchy
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue;
                String propName = f.getName();
                if (seenProperties.add(propName)) {
                    f.setAccessible(true);
                    Method getterMethod = getters.get(propName);
                    Method setterMethod = setters.get(propName);

                    MethodHandle getterHandle = (getterMethod != null)
                            ? LOOKUP.unreflect(getterMethod)
                            : LOOKUP.unreflectGetter(f);

                    MethodHandle setterHandle = null;
                    if (setterMethod != null) {
                        setterHandle = LOOKUP.unreflect(setterMethod);
                    } else if (!Modifier.isFinal(f.getModifiers())) {
                        setterHandle = LOOKUP.unreflectSetter(f);
                    }

                    properties.add(new PropertyDescriptor(propName, f.getType(), f.getGenericType(), getterHandle, setterHandle));
                }
            }
            current = current.getSuperclass();
        }

        return new ClassDescriptor(clazz, false, constructorHandle, properties, new Class<?>[0]);
    }
}
