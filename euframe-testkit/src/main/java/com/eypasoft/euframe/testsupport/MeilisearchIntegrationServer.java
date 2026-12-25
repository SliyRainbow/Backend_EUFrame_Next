package com.eypasoft.euframe.testsupport;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/**
 * 集成测试共享的一次性真实 Meilisearch 容器，复用 {@link MiddlewareImages#MEILISEARCH} 固定镜像摘要。
 */
public final class MeilisearchIntegrationServer {
    public static final String MASTER_KEY = "euframe-integration-meili-master-key-2026";

    private static final DockerImageName IMAGE = DockerImageName.parse(MiddlewareImages.MEILISEARCH);
    private static final GenericContainer<?> MEILISEARCH = new GenericContainer<>(IMAGE)
            .withExposedPorts(7700)
            .withEnv("MEILI_ENV", "development")
            .withEnv("MEILI_MASTER_KEY", MASTER_KEY)
            .withEnv("MEILI_NO_ANALYTICS", "true")
            .withEnv("MEILI_MAX_INDEXING_MEMORY", "256Mb")
            .waitingFor(Wait.forHttp("/health").forPort(7700).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(45)));

    private MeilisearchIntegrationServer() {
    }

    public static String baseUrl() {
        start();
        return "http://" + MEILISEARCH.getHost() + ":" + MEILISEARCH.getMappedPort(7700);
    }

    private static void start() {
        if (!MEILISEARCH.isRunning()) {
            synchronized (MeilisearchIntegrationServer.class) {
                if (!MEILISEARCH.isRunning()) {
                    MEILISEARCH.start();
                }
            }
        }
    }
}
