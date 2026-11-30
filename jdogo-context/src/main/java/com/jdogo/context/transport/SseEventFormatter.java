package com.jdogo.context.transport;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

/**
 * Utility for formatting ContextEvents into standard W3C Server-Sent Events (SSE).
 */
public final class SseEventFormatter {

    private SseEventFormatter() {}

    /**
     * Formats a ContextEvent into standard SSE framing:
     * <pre>
     * event: DELTA_PUBLISHED
     * id: tenant:ctx:version
     * data: ...
     * \n\n
     * </pre>
     */
    public static String format(ContextEvent event) {
        StringBuilder sb = new StringBuilder();
        sb.append("event: ").append(event.eventType().name()).append("\n");
        sb.append("id: ").append(event.tenantId()).append(":").append(event.contextId()).append(":").append(event.version()).append("\n");
        
        // Multi-line data prefixing
        try (BufferedReader reader = new BufferedReader(new StringReader(event.payload()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append("data: ").append(line).append("\n");
            }
        } catch (IOException ignored) {}

        sb.append("\n");
        return sb.toString();
    }
}
