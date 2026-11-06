package com.jdogo.spring.boot;

import com.jdogo.api.JDogoMapper;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public class JDogoHttpMessageConverter {

    public static final String MEDIA_TYPE_JDOGO = "application/jdogo";
    public static final String MEDIA_TYPE_COMPACT = "application/jdogo+compact";
    public static final String MEDIA_TYPE_TYPED = "application/jdogo+typed";

    private final JDogoMapper mapper;
    private final Charset defaultCharset;

    public JDogoHttpMessageConverter() {
        this(JDogoCoreMapper.create());
    }

    public JDogoHttpMessageConverter(JDogoMapper mapper) {
        this(mapper, StandardCharsets.UTF_8);
    }

    public JDogoHttpMessageConverter(JDogoMapper mapper, Charset defaultCharset) {
        this.mapper = mapper;
        this.defaultCharset = defaultCharset;
    }

    public JDogoMapper getMapper() {
        return mapper;
    }

    public boolean canRead(Class<?> clazz, String mediaType) {
        return isSupportedMediaType(mediaType);
    }

    public boolean canWrite(Class<?> clazz, String mediaType) {
        return isSupportedMediaType(mediaType);
    }

    public boolean isSupportedMediaType(String mediaType) {
        if (mediaType == null) return false;
        return mediaType.contains(MEDIA_TYPE_JDOGO) ||
               mediaType.contains(MEDIA_TYPE_COMPACT) ||
               mediaType.contains(MEDIA_TYPE_TYPED);
    }

    public <T> T read(Class<T> clazz, InputStream inputStream) throws IOException {
        return mapper.read(inputStream, clazz);
    }

    public void write(Object t, String contentType, OutputStream outputStream) throws IOException {
        mapper.write(t, outputStream);
    }
}
