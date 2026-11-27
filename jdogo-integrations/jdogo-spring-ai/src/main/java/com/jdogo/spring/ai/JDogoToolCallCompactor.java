package com.jdogo.spring.ai;

import com.jdogo.core.doc.DocCodec;

import java.util.Map;

/**
 * Tool-call helper for any Java agent framework (Spring AI, LangChain4j, plain OpenAI or Anthropic clients).
 * Writes tool results as JDogo documents and reads JDogo arguments back. It has no framework dependency:
 * call it from inside your tool method.
 */
public class JDogoToolCallCompactor {

    /**
     * Compacts a tool response payload (e.g. List of records or Map) into JDogo format.
     */
    public String compactToolResponse(Object payload) {
        if (payload == null) return "";
        if (payload instanceof String s) {
            if (s.trim().startsWith("{") || s.trim().startsWith("[")) {
                try {
                    Object parsed = DocCodec.decode(s);
                    if (parsed != null) return DocCodec.encode(parsed);
                } catch (Exception ignored) {}
            }
            return s;
        }
        return DocCodec.encode(payload);
    }

    /**
     * Decompacts a JDogo-formatted tool argument string back into a standard Object (List or Map).
     */
    public Object decompactToolArguments(String jdogoArgs) {
        if (jdogoArgs == null || jdogoArgs.isBlank()) return Map.of();
        return DocCodec.decode(jdogoArgs);
    }
}
