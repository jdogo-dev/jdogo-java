package com.jdogo.api;

import com.jdogo.api.exception.JDogoException;

import java.lang.reflect.Method;

public final class JDogoMapperFactory {

    private static final String DEFAULT_MAPPER_CLASS = "com.jdogo.core.mapper.JDogoCoreMapper";

    private JDogoMapperFactory() {}

    public static JDogoMapper createDefault() {
        return create(JDogoConfig.defaults());
    }

    public static JDogoMapper create(JDogoConfig config) {
        try {
            Class<?> clazz = Class.forName(DEFAULT_MAPPER_CLASS);
            Method factoryMethod = clazz.getMethod("create", JDogoConfig.class);
            return (JDogoMapper) factoryMethod.invoke(null, config);
        } catch (ClassNotFoundException e) {
            throw new JDogoException("JDogo core implementation not found on classpath: " + DEFAULT_MAPPER_CLASS, e);
        } catch (Exception e) {
            throw new JDogoException("Failed to instantiate JDogoMapper", e);
        }
    }
}
