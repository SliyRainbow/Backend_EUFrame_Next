package com.eypasoft.euframe.testsupport;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/** Shared disposable Redis used by integration tests. */
public final class RedisIntegrationServer {
    private static final DockerImageName IMAGE = DockerImageName.parse(MiddlewareImages.REDIS);
    private static final GenericContainer<?> REDIS = new GenericContainer<>(IMAGE)
            .withExposedPorts(6379)
            .withCommand("redis-server", "--save", "", "--appendonly", "no")
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofSeconds(30)));

    private RedisIntegrationServer() {
    }

    public static String host() {
        start();
        return REDIS.getHost();
    }

    public static int port() {
        start();
        return REDIS.getMappedPort(6379);
    }

    private static void start() {
        if (!REDIS.isRunning()) {
            synchronized (RedisIntegrationServer.class) {
                if (!REDIS.isRunning()) REDIS.start();
            }
        }
    }
}
