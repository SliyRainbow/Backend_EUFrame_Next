package com.eypasoft.euframe.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.AbstractHealthIndicator;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

@Component("clamAv")
@ConditionalOnProperty(name = "app.content.media-upload.malware-scan.mode", havingValue = "clamav")
public class ClamAvHealthIndicator extends AbstractHealthIndicator {
    private static final byte[] PING_COMMAND = "zPING\0".getBytes(StandardCharsets.US_ASCII);
    private final String host;
    private final int port;
    private final int timeoutMs;

    public ClamAvHealthIndicator(
            @Value("${app.content.media-upload.malware-scan.clamav.host:localhost}") String host,
            @Value("${app.content.media-upload.malware-scan.clamav.port:3310}") int port,
            @Value("${app.content.media-upload.malware-scan.clamav.connect-timeout-ms:2000}") int timeoutMs
    ) {
        this.host = host;
        this.port = port;
        this.timeoutMs = Math.max(250, Math.min(timeoutMs, 5000));
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write(PING_COMMAND);
            socket.getOutputStream().flush();

            ByteArrayOutputStream response = new ByteArrayOutputStream();
            for (int value; (value = socket.getInputStream().read()) != -1 && value != 0;) {
                if (response.size() >= 32) throw new IllegalStateException("ClamAV PING response is too large");
                response.write(value);
            }
            String status = response.toString(StandardCharsets.US_ASCII).trim();
            if (!"PONG".equals(status)) throw new IllegalStateException("ClamAV did not return PONG");
            builder.up().withDetail("engine", "clamav");
        }
    }
}
