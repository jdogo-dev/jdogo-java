package com.jdogo.core.reflect;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Type;

public record PropertyDescriptor(
        String name,
        Class<?> type,
        Type genericType,
        MethodHandle getter,
        MethodHandle setter
) {
    public Object get(Object target) throws Exception {
        if (getter == null) return null;
        try {
            return getter.invoke(target);
        } catch (Exception e) {
            throw e;
        } catch (Throwable t) {
            throw new Exception("Failed to read property: " + name, t);
        }
    }

    public void set(Object target, Object value) throws Exception {
        if (setter != null) {
            try {
                setter.invoke(target, value);
            } catch (Exception e) {
                throw e;
            } catch (Throwable t) {
                throw new Exception("Failed to write property: " + name, t);
            }
        }
    }
}
