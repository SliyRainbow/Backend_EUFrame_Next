package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.GenericContainer;

import static org.assertj.core.api.Assertions.assertThat;

/** Full application, fresh migrations and actual HTTP cookies; no authentication mocks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=", "spring.profiles.active=dev",
        "app.security.cookie-secure=false",
        "jwt.secret=0123456789abcdef0123456789abcdef", "jwt.issuer=euframe", "jwt.audience=euframe-web",
        "app.security.configuration-master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "spring.data.redis.username=", "spring.data.redis.password="
})
@DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
abstract class ApplicationHttpTestSupport {
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(PostgresTestImage.NAME);
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    private static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.1-management-alpine")
            .withPluginsEnabled("rabbitmq_stomp").withExposedPorts(5672, 15672, 61613);

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry properties) {
        POSTGRES.start();
        REDIS.start();
        RABBIT.start();
        configureApplicationRedisAcl();
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.username", () -> "euframe_app");
        properties.add("spring.data.redis.password", () -> "integration-redis-password");
        properties.add("spring.rabbitmq.host", RABBIT::getHost);
        properties.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        properties.add("stomp.relay.host", RABBIT::getHost);
        properties.add("stomp.relay.port", () -> RABBIT.getMappedPort(61613));
        properties.add("stomp.relay.login", RABBIT::getAdminUsername);
        properties.add("stomp.relay.passcode", RABBIT::getAdminPassword);
    }

    private static void configureApplicationRedisAcl() {
        var command = new java.util.ArrayList<>(java.util.List.of(
                "redis-cli", "ACL", "SETUSER", "euframe_app", "reset", "on", ">integration-redis-password"));
        command.addAll(java.util.List.of("""
                resetchannels ~euframe:cache:v1:* ~rate-limit:* ~jwt:blacklist:* ~jwt:user-cutoff:*
                ~video:room:* ~session:loc:*
                +@read +@write +@keyspace +@string +@set +@hash +@list +@sortedset
                +@scripting +@transaction +@connection -@dangerous +info
                """.strip().split("\\s+")));
        try {
            for (String permissions : java.util.List.of("redis/socket-presence-permissions.txt", "redis/qq-oauth-permissions.txt")) {
                new org.springframework.core.io.ClassPathResource(permissions)
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8).lines()
                        .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .forEach(line -> command.addAll(java.util.List.of(line.split("\\s+"))));
            }
            var result = REDIS.execInContainer(command.toArray(String[]::new));
            assertThat(result.getExitCode()).isZero();
            assertThat(result.getStdout().trim()).isEqualTo("OK");
        } catch (Exception failure) {
            throw new IllegalStateException("Could not configure the disposable application's Redis allowlist", failure);
        }
    }

    @LocalServerPort int port;

}
