package com.jdogo.observability;

import java.util.Objects;
import java.util.UUID;

/**
 * W3C Trace Context representation for distributed agent context tracing.
 * Follows the W3C Trace Context specification:
 * {@code version-traceId-spanId-traceFlags} (e.g. {@code 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01}).
 */
public record ContextTraceContext(
        String version,
        String traceId,
        String spanId,
        String traceFlags
) {
    public ContextTraceContext {
        Objects.requireNonNull(traceId, "traceId required");
        Objects.requireNonNull(spanId, "spanId required");
        if (version == null) version = "00";
        if (traceFlags == null) traceFlags = "01";
    }

    public static ContextTraceContext createRandom() {
        String tId = UUID.randomUUID().toString().replace("-", "");
        String sId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return new ContextTraceContext("00", tId, sId, "01");
    }

    public static ContextTraceContext parseW3CTraceparent(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return null;
        }
        String[] parts = traceparent.trim().split("-");
        if (parts.length < 4) {
            throw new IllegalArgumentException("Invalid W3C traceparent format: " + traceparent);
        }
        return new ContextTraceContext(parts[0], parts[1], parts[2], parts[3]);
    }

    public String toW3CTraceparent() {
        return version + "-" + traceId + "-" + spanId + "-" + traceFlags;
    }

    public ContextTraceContext createChildSpan() {
        String newSpanId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return new ContextTraceContext(version, traceId, newSpanId, traceFlags);
    }
}
