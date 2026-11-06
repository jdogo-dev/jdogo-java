package com.jdogo.core.format;

import com.jdogo.api.FormatMode;
import com.jdogo.api.exception.JDogoException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class FormatCodecRegistry {

    private static final Map<FormatMode, FormatCodec> CODECS = new ConcurrentHashMap<>();

    private FormatCodecRegistry() {}

    public static void register(FormatCodec codec) {
        CODECS.put(codec.getMode(), codec);
    }

    public static FormatCodec get(FormatMode mode) {
        FormatCodec codec = CODECS.get(mode);
        if (codec == null) {
            // Lazy load standard implementations by convention
            tryLoad(mode);
            codec = CODECS.get(mode);
        }
        if (codec == null) {
            throw new JDogoException("No FormatCodec registered for mode: " + mode);
        }
        return codec;
    }

    private static void tryLoad(FormatMode mode) {
        String className = switch (mode) {
            case COMPACT -> "com.jdogo.format.compact.CompactFormatCodec";
            case TYPED -> "com.jdogo.format.typed.TypedFormatCodec";
            case JSON -> "com.jdogo.format.json.JsonFormatCodec";
            case TOON -> "com.jdogo.format.toon.ToonFormatCodec";
            case ADAPTIVE -> "com.jdogo.ai.optimizer.AdaptiveFormatCodec";
        };
        try {
            Class<?> clazz = Class.forName(className);
            FormatCodec codec = (FormatCodec) clazz.getDeclaredConstructor().newInstance();
            register(codec);
        } catch (Throwable ignored) {
            // Module might not be on classpath yet
        }
    }
}
