package com.jdogo.context.store.redis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocketFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    @DisplayName("tls() opens with a TLS handshake and never sends AUTH in clear text to a plain-text server")
    void testTlsNeverSendsPasswordInClear() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CompletableFuture<byte[]> received = CompletableFuture.supplyAsync(() -> {
                try (Socket client = server.accept()) {
                    client.setSoTimeout(2000);
                    InputStream in = client.getInputStream();
                    byte[] buf = new byte[64];
                    int n = in.read(buf);
                    // Answer like a plain-text Redis would, which is not a TLS record
                    client.getOutputStream().write("-ERR unknown command\r\n".getBytes(StandardCharsets.UTF_8));
                    return n > 0 ? java.util.Arrays.copyOf(buf, n) : new byte[0];
                } catch (Exception e) {
                    return new byte[0];
                }
            });

            assertThatThrownBy(() -> SocketRedisAdapter.tls("127.0.0.1", server.getLocalPort(), 2000, "s3cret"))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("Failed to connect to Redis");

            byte[] first = received.get(5, TimeUnit.SECONDS);
            assertThat(first).isNotEmpty();
            assertThat(first[0]).as("first byte is a TLS handshake record").isEqualTo((byte) 0x16);
            assertThat(new String(first, StandardCharsets.ISO_8859_1)).doesNotContain("AUTH").doesNotContain("s3cret");
        }
    }

    @Test
    @DisplayName("isAvailable over TLS is false against a plain-text server")
    void testIsAvailableTlsAgainstPlainServer() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CompletableFuture.runAsync(() -> {
                try (Socket client = server.accept()) {
                    client.getInputStream().read(new byte[64]);
                    client.getOutputStream().write("+PONG\r\n".getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) {
                }
            });
            assertThat(SocketRedisAdapter.isAvailable("127.0.0.1", server.getLocalPort(), 1000,
                    (SSLSocketFactory) SSLSocketFactory.getDefault())).isFalse();
        }
    }
}
