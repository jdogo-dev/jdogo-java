package com.jdogo.mcp;

import java.util.*;

public final class McpToolResponse {

    private final List<McpContent> content;
    private final boolean isError;
    private final Map<String, Object> metadata;

    public McpToolResponse(List<McpContent> content, boolean isError, Map<String, Object> metadata) {
        this.content = Collections.unmodifiableList(new ArrayList<>(content));
        this.isError = isError;
        this.metadata = (metadata != null) ? Collections.unmodifiableMap(new LinkedHashMap<>(metadata)) : Collections.emptyMap();
    }

    public static McpToolResponse success(String text) {
        return new McpToolResponse(List.of(McpContent.text(text)), false, Collections.emptyMap());
    }

    public static McpToolResponse error(String errorMessage) {
        return new McpToolResponse(List.of(McpContent.text(errorMessage)), true, Collections.emptyMap());
    }

    public List<McpContent> getContent() {
        return content;
    }

    public boolean isError() {
        return isError;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public McpToolResponse withContent(List<McpContent> newContent) {
        return new McpToolResponse(newContent, this.isError, this.metadata);
    }
}
