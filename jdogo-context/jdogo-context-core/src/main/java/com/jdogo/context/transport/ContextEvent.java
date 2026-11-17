package com.jdogo.context.transport;

import java.util.Objects;

/**
 * Event representing an asynchronous state transition in an agent swarm context.
 */
public record ContextEvent(
        String tenantId,
        String contextId,
        long version,
        EventType eventType,
        String payload,
        long timestamp
) {
    public enum EventType {
        SNAPSHOT_PUBLISHED,
        DELTA_PUBLISHED,
        CONTEXT_RESET,
        LEASE_EXPIRED,
        TAMPER_DETECTED
    }

    public ContextEvent {
        Objects.requireNonNull(tenantId, "tenantId required");
        Objects.requireNonNull(contextId, "contextId required");
        Objects.requireNonNull(eventType, "eventType required");
    }

    public static ContextEvent snapshot(String tenantId, String contextId, long version, String wirePayload) {
        return new ContextEvent(tenantId, contextId, version, EventType.SNAPSHOT_PUBLISHED, wirePayload, System.currentTimeMillis());
    }

    public static ContextEvent delta(String tenantId, String contextId, long version, String wirePayload) {
        return new ContextEvent(tenantId, contextId, version, EventType.DELTA_PUBLISHED, wirePayload, System.currentTimeMillis());
    }
}
