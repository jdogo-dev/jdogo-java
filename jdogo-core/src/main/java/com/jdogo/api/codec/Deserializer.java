package com.jdogo.api.codec;

import java.io.Reader;

@FunctionalInterface
public interface Deserializer<T> {
    T deserialize(Reader reader) throws Exception;
}
