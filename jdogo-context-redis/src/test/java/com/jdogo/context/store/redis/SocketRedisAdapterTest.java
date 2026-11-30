package com.jdogo.context.store.redis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SocketRedisAdapterTest {

    @Test
    @DisplayName("isAvailable returns false cleanly when port is closed without throwing exception")
    void testIsAvailableClosedPort() {
        boolean available = SocketRedisAdapter.isAvailable("127.0.0.1", 54321, 200);
        assertThat(available).isFalse();
    }

    @Test
    @DisplayName("connectOrFallback falls back to in-memory store when Redis is offline")
    void testConnectOrFallbackOffline() {
        RedisContextStore store = RedisContextStore.connectOrFallback("127.0.0.1", 54321, 300);
        assertThat(store).isNotNull();
    }
}
