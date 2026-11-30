package com.jdogo.context.transport;

import java.util.function.Consumer;

/**
 * Pluggable event transport SPI for streaming context synchronization across agent swarms.
 * Supported backends: In-Memory broadcast, NATS JetStream, Kafka, and SSE HTTP streaming.
 */
public interface ContextEventTransport {

    /**
     * Publishes a context event to the streaming fabric.
     */
    void publish(ContextEvent event);

    /**
     * Subscribes to context events for a specific tenant and context identifier.
     * @return AutoCloseable subscription handle
     */
    AutoCloseable subscribe(String tenantId, String contextId, Consumer<ContextEvent> subscriber);

    /**
     * Subscribes to all context events for a specific tenant.
     * @return AutoCloseable subscription handle
     */
    AutoCloseable subscribeTenant(String tenantId, Consumer<ContextEvent> subscriber);
}
