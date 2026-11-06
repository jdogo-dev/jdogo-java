package com.jdogo.ai.optimizer;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.core.format.FormatCodec;
import com.jdogo.core.format.FormatCodecRegistry;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;

public class AdaptiveFormatCodec implements FormatCodec {

    static {
        FormatCodecRegistry.register(new AdaptiveFormatCodec());
    }

    private final JDogoOptimizer defaultOptimizer = JDogoOptimizer.builder().build();

    @Override
    public FormatMode getMode() {
        return FormatMode.ADAPTIVE;
    }

    @Override
    public void encode(Object value, Writer writer, JDogoConfig config) throws Exception {
        OptimizedPayload payload = defaultOptimizer.optimize(value);
        writer.write(payload.content());
    }

    @Override
    public <T> T decode(Reader reader, Class<T> type, Type genericType, JDogoConfig config) throws Exception {
        // Fallback to Compact or detected format
        FormatCodec compactCodec = FormatCodecRegistry.get(FormatMode.COMPACT);
        return compactCodec.decode(reader, type, genericType, config);
    }
}
