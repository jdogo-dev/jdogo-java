package com.jdogo.context.transport;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ContextEventTransportTest {

    @Test
    @DisplayName("Publishes and receives events on specific context subscription")
    void testContextSubscription() throws Exception {
        InMemoryEventTransport transport = new InMemoryEventTransport();
        List<ContextEvent> received = new ArrayList<>();

        AutoCloseable sub = transport.subscribe("tenant-1", "ctx-alpha", received::add);

        ContextEvent event1 = ContextEvent.delta("tenant-1", "ctx-alpha", 2L, "!JDOGO/2 @mode DELTA\n~key=val\n@end");
        ContextEvent eventOther = ContextEvent.delta("tenant-1", "ctx-beta", 2L, "!JDOGO/2 @mode DELTA\n~other=val\n@end");

        transport.publish(event1);
        transport.publish(eventOther);

        assertThat(received).hasSize(1);
        assertThat(received.get(0).contextId()).isEqualTo("ctx-alpha");
        assertThat(received.get(0).version()).isEqualTo(2L);

        // Unsubscribe
        sub.close();
        transport.publish(event1);
        assertThat(received).hasSize(1); // unchanged
    }

    @Test
    @DisplayName("Publishes and receives events on tenant-wide subscription")
    void testTenantSubscription() throws Exception {
        InMemoryEventTransport transport = new InMemoryEventTransport();
        List<ContextEvent> received = new ArrayList<>();

        try (AutoCloseable ignored = transport.subscribeTenant("tenant-corp", received::add)) {
            transport.publish(ContextEvent.snapshot("tenant-corp", "ctx-1", 1L, "payload1"));
            transport.publish(ContextEvent.delta("tenant-corp", "ctx-2", 2L, "payload2"));
            transport.publish(ContextEvent.delta("tenant-other", "ctx-3", 1L, "payload3"));

            assertThat(received).hasSize(2);
            assertThat(received.get(0).contextId()).isEqualTo("ctx-1");
            assertThat(received.get(1).contextId()).isEqualTo("ctx-2");
        }
    }

    @Test
    @DisplayName("Formats events into standard W3C Server-Sent Events (SSE)")
    void testSseFormatting() {
        ContextEvent event = ContextEvent.delta("tenant-x", "ctx-9", 3L, "!JDOGO/2 @mode DELTA\n~status=ACTIVE\n@end");
        String sse = SseEventFormatter.format(event);

        assertThat(sse).startsWith("event: DELTA_PUBLISHED\n");
        assertThat(sse).contains("id: tenant-x:ctx-9:3\n");
        assertThat(sse).contains("data: !JDOGO/2 @mode DELTA\n");
        assertThat(sse).contains("data: ~status=ACTIVE\n");
        assertThat(sse).endsWith("\n\n");
    }
}
