package com.jdogo.context.transport;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * High-speed concurrent in-memory broadcast transport for local agent swarms.
 */
public class InMemoryEventTransport implements ContextEventTransport {

    private final Map<String, List<Consumer<ContextEvent>>> contextSubscribers = new ConcurrentHashMap<>();
    private final Map<String, List<Consumer<ContextEvent>>> tenantSubscribers = new ConcurrentHashMap<>();

    @Override
    public void publish(ContextEvent event) {
        Objects.requireNonNull(event, "event required");

        // 1. Dispatch to exact context subscribers
        String key = topicKey(event.tenantId(), event.contextId());
        List<Consumer<ContextEvent>> cSubs = contextSubscribers.get(key);
        if (cSubs != null) {
            for (Consumer<ContextEvent> sub : cSubs) {
                sub.accept(event);
            }
        }

        // 2. Dispatch to tenant-wide subscribers
        List<Consumer<ContextEvent>> tSubs = tenantSubscribers.get(event.tenantId());
        if (tSubs != null) {
            for (Consumer<ContextEvent> sub : tSubs) {
                sub.accept(event);
            }
        }
    }

    @Override
    public AutoCloseable subscribe(String tenantId, String contextId, Consumer<ContextEvent> subscriber) {
        String key = topicKey(tenantId, contextId);
        List<Consumer<ContextEvent>> list = contextSubscribers.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>());
        list.add(subscriber);
        return () -> list.remove(subscriber);
    }

    @Override
    public AutoCloseable subscribeTenant(String tenantId, Consumer<ContextEvent> subscriber) {
        List<Consumer<ContextEvent>> list = tenantSubscribers.computeIfAbsent(tenantId, k -> new CopyOnWriteArrayList<>());
        list.add(subscriber);
        return () -> list.remove(subscriber);
    }

    private static String topicKey(String tenantId, String contextId) {
        return tenantId + ":" + contextId;
    }
}
