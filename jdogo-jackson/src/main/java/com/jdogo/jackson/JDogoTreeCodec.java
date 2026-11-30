package com.jdogo.jackson;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.core.doc.DocCodec;

/**
 * Converts between Jackson's {@link JsonNode} trees and JDogo documents.
 *
 * Lossless in both directions: keys keep their order, nested objects and lists survive, and strings
 * that look like numbers stay strings. {@link FormatMode#TYPED} adds the {@code !JDOGO/2 @doc} marker;
 * {@link FormatMode#JSON} returns plain JSON. Every other mode writes the compact document.
 */
public class JDogoTreeCodec {

    private static final String TYPED_MARKER = "!JDOGO/2 @doc\n";

    private final ObjectMapper objectMapper;
    private final JDogoConfig config;

    public JDogoTreeCodec() {
        this(new ObjectMapper(), JDogoConfig.defaults());
    }

    public JDogoTreeCodec(ObjectMapper objectMapper) {
        this(objectMapper, JDogoConfig.defaults());
    }

    public JDogoTreeCodec(ObjectMapper objectMapper, JDogoConfig config) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.config = config != null ? config : JDogoConfig.defaults();
    }

    /** Writes the tree in the configured format mode. */
    public String toJDogo(JsonNode node) {
        return toJDogo(node, config.getFormatMode());
    }

    public String toJDogo(JsonNode node, FormatMode mode) {
        if (mode == FormatMode.JSON) {
            return node == null ? "null" : node.toString();
        }
        Object value = node == null || node.isNull() ? null : objectMapper.convertValue(node, Object.class);
        DocCodec.checkDepth(value, config.getMaxDepth());
        String text = DocCodec.encode(value);
        return mode == FormatMode.TYPED ? TYPED_MARKER + text : text;
    }

    /** Reads a JDogo document (compact or typed) or plain JSON back into a tree. */
    public JsonNode fromJDogo(String payload) {
        if (payload == null || payload.isBlank()) {
            return objectMapper.nullNode();
        }
        String text = payload.startsWith(TYPED_MARKER) ? payload.substring(TYPED_MARKER.length())
                : payload.startsWith("!JDOGO/2 @doc\r\n") ? payload.substring(TYPED_MARKER.length() + 1)
                : payload;
        Object value = DocCodec.decode(text, config.getMaxDepth(), config.getMaxCollectionSize());
        return value == null ? objectMapper.nullNode() : objectMapper.valueToTree(value);
    }

    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }
}
