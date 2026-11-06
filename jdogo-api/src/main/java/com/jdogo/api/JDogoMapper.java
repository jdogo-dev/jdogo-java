package com.jdogo.api;

import com.jdogo.api.type.TypeReference;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;

public interface JDogoMapper {

    String encode(Object value);

    <T> T decode(String payload, Class<T> type);

    <T> T decode(String payload, TypeReference<T> typeReference);

    void write(Object value, OutputStream output);

    void write(Object value, Writer writer);

    <T> T read(InputStream input, Class<T> type);

    <T> T read(InputStream input, TypeReference<T> typeReference);

    <T> T read(Reader reader, Class<T> type);

    <T> T read(Reader reader, TypeReference<T> typeReference);

    JDogoConfig getConfig();

    JDogoMapper withConfig(JDogoConfig config);

    JDogoMapper withFormat(FormatMode mode);

    static JDogoMapper create() {
        return JDogoMapperFactory.createDefault();
    }

    static JDogoMapper create(JDogoConfig config) {
        return JDogoMapperFactory.create(config);
    }
}
