package com.eypasoft.euframe.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ClamAvHealthIndicatorTest {

    @Test
    void reportsUpOnlyWhenDaemonReturnsPong() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CompletableFuture<Void> daemon = CompletableFuture.runAsync(() -> {
                try (var socket = server.accept()) {
                    socket.getInputStream().readNBytes("zPING\0".length());
                    socket.getOutputStream().write("PONG\0".getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });

            var indicator = new ClamAvHealthIndicator("127.0.0.1", server.getLocalPort(), 1000);
            assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
            daemon.get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void reportsDownWhenDaemonIsUnavailable() throws Exception {
        int unusedPort;
        try (ServerSocket server = new ServerSocket(0)) {
            unusedPort = server.getLocalPort();
        }
        var indicator = new ClamAvHealthIndicator("127.0.0.1", unusedPort, 250);
        assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
    }
}
