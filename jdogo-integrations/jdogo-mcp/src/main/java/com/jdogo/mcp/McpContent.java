package com.jdogo.mcp;

public record McpContent(String type, String text) {
    public static McpContent text(String text) {
        return new McpContent("text", text);
    }
}
