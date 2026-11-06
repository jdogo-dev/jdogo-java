package com.jdogo.core.mapper;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.JDogoSerializationException;
import com.jdogo.api.type.TypeReference;
import com.jdogo.core.format.FormatCodec;
import com.jdogo.core.format.FormatCodecRegistry;

import java.io.*;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

public class JDogoCoreMapper implements JDogoMapper {

    private final JDogoConfig config;

    public JDogoCoreMapper() {
        this(JDogoConfig.defaults());
    }

    public JDogoCoreMapper(JDogoConfig config) {
        this.config = config != null ? config : JDogoConfig.defaults();
    }

    public static JDogoCoreMapper create() {
        return new JDogoCoreMapper();
    }

    public static JDogoCoreMapper create(JDogoConfig config) {
        return new JDogoCoreMapper(config);
    }

    @Override
    public String encode(Object value) {
        StringWriter writer = new StringWriter();
        write(value, writer);
        return writer.toString();
    }

    @Override
    public <T> T decode(String payload, Class<T> type) {
        if (payload == null || payload.isBlank()) return null;
        return read(new StringReader(payload), type);
    }

    @Override
    public <T> T decode(String payload, TypeReference<T> typeReference) {
        if (payload == null || payload.isBlank()) return null;
        return read(new StringReader(payload), typeReference);
    }

    @Override
    public void write(Object value, OutputStream output) {
        OutputStreamWriter writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
        write(value, writer);
        try {
            writer.flush();
        } catch (IOException e) {
            throw new JDogoSerializationException("Failed to flush output stream", e);
        }
    }

    @Override
    public void write(Object value, Writer writer) {
        try {
            FormatMode mode = detectOrGetMode(value);
            FormatCodec codec = FormatCodecRegistry.get(mode);
            codec.encode(value, writer, config);
        } catch (Exception e) {
            throw new JDogoSerializationException("Serialization failed: " + e.getMessage(), e);
        }
    }

    @Override
    public <T> T read(InputStream input, Class<T> type) {
        return read(new InputStreamReader(input, StandardCharsets.UTF_8), type);
    }

    @Override
    public <T> T read(InputStream input, TypeReference<T> typeReference) {
        return read(new InputStreamReader(input, StandardCharsets.UTF_8), typeReference);
    }

    @Override
    public <T> T read(Reader reader, Class<T> type) {
        return readInternal(reader, type, type);
    }

    @Override
    public <T> T read(Reader reader, TypeReference<T> typeReference) {
        Type genericType = typeReference.getType();
        Class<?> rawClass = resolveRawClass(genericType);
        @SuppressWarnings("unchecked")
        Class<T> type = (Class<T>) rawClass;
        return readInternal(reader, type, genericType);
    }

    private <T> T readInternal(Reader reader, Class<T> type, Type genericType) {
        try {
            // Buffer the reader slightly to sniff format if needed
            BufferedReader bufferedReader = (reader instanceof BufferedReader br) ? br : new BufferedReader(reader);
            bufferedReader.mark(1024);
            char[] headerBuf = new char[256];
            int readCount = bufferedReader.read(headerBuf);
            bufferedReader.reset();

            FormatMode mode = config.getFormatMode();
            if (readCount > 0) {
                String snippet = new String(headerBuf, 0, readCount).trim();
                if (snippet.startsWith("!JDOGO/2 @mode TYPED") || snippet.contains("@mode TYPED")) {
                    mode = FormatMode.TYPED;
                } else if (mode == FormatMode.ADAPTIVE) {
                    if (snippet.startsWith("{") && snippet.contains("\":")) {
                        mode = FormatMode.JSON;
                    } else if (snippet.startsWith("@")) {
                        mode = FormatMode.COMPACT;
                    } else {
                        mode = FormatMode.COMPACT;
                    }
                }
            }

            FormatCodec codec = FormatCodecRegistry.get(mode);
            return codec.decode(bufferedReader, type, genericType, config);
        } catch (Exception e) {
            throw new JDogoDeserializationException("Deserialization failed: " + e.getMessage(), e);
        }
    }

    private FormatMode detectOrGetMode(Object value) {
        return config.getFormatMode();
    }

    private Class<?> resolveRawClass(Type type) {
        if (type instanceof Class<?> c) return c;
        if (type instanceof java.lang.reflect.ParameterizedType pt) {
            return (Class<?>) pt.getRawType();
        }
        return Object.class;
    }

    @Override
    public JDogoConfig getConfig() {
        return config;
    }

    @Override
    public JDogoMapper withConfig(JDogoConfig newConfig) {
        return new JDogoCoreMapper(newConfig);
    }

    @Override
    public JDogoMapper withFormat(FormatMode mode) {
        JDogoConfig newConfig = JDogoConfig.builder()
                .formatMode(mode)
                .prettyPrint(config.isPrettyPrint())
                .maxDepth(config.getMaxDepth())
                .maxCollectionSize(config.getMaxCollectionSize())
                .maxPayloadBytes(config.getMaxPayloadBytes())
                .referenceTracking(config.isReferenceTracking())
                .strictTypeValidation(config.isStrictTypeValidation())
                .preserveNullFields(config.isPreserveNullFields())
                .build();
        return new JDogoCoreMapper(newConfig);
    }
}
