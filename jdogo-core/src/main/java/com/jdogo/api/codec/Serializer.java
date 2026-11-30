package com.jdogo.api.codec;

import java.io.IOException;
import java.io.Writer;

@FunctionalInterface
public interface Serializer<T> {
    void serialize(T value, Writer writer) throws IOException;
}
