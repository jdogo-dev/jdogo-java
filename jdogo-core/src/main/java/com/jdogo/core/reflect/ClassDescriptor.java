package com.jdogo.core.reflect;

import java.lang.invoke.MethodHandle;
import java.util.*;

public final class ClassDescriptor {

    private final Class<?> targetClass;
    private final boolean isRecord;
    private final MethodHandle constructor;
    private final List<PropertyDescriptor> properties;
    private final Map<String, PropertyDescriptor> propertyMap;
    private final Class<?>[] recordComponentTypes;

    public ClassDescriptor(
            Class<?> targetClass,
            boolean isRecord,
            MethodHandle constructor,
            List<PropertyDescriptor> properties,
            Class<?>[] recordComponentTypes
    ) {
        this.targetClass = targetClass;
        this.isRecord = isRecord;
        this.constructor = constructor;
        this.properties = Collections.unmodifiableList(new ArrayList<>(properties));
        this.recordComponentTypes = recordComponentTypes;

        Map<String, PropertyDescriptor> map = new LinkedHashMap<>();
        for (PropertyDescriptor p : properties) {
            map.put(p.name(), p);
            map.put(p.name().toLowerCase(), p);
        }
        this.propertyMap = Collections.unmodifiableMap(map);
    }

    public Class<?> getTargetClass() {
        return targetClass;
    }

    public boolean isRecord() {
        return isRecord;
    }

    public List<PropertyDescriptor> getProperties() {
        return properties;
    }

    public PropertyDescriptor getProperty(String name) {
        PropertyDescriptor p = propertyMap.get(name);
        if (p == null) {
            p = propertyMap.get(name.toLowerCase());
        }
        return p;
    }

    public Object newInstance(Object... args) throws Exception {
        if (constructor == null) {
            throw new IllegalStateException("No accessible constructor found for " + targetClass.getName());
        }
        try {
            if (isRecord) {
                return constructor.invokeWithArguments(args);
            } else {
                return constructor.invoke();
            }
        } catch (Exception e) {
            throw e;
        } catch (Throwable t) {
            throw new Exception("Failed to instantiate " + targetClass.getName(), t);
        }
    }

    public Class<?>[] getRecordComponentTypes() {
        return recordComponentTypes;
    }
}
