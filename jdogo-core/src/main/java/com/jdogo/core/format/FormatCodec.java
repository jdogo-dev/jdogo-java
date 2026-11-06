package com.jdogo.core.format;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;

public interface FormatCodec {

    FormatMode getMode();

    void encode(Object value, Writer writer, JDogoConfig config) throws Exception;

    <T> T decode(Reader reader, Class<T> type, Type genericType, JDogoConfig config) throws Exception;
}
