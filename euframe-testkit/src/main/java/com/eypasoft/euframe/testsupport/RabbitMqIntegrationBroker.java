package com.eypasoft.euframe.testsupport;

import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/** Shared disposable RabbitMQ broker used by integration tests. */
public final class RabbitMqIntegrationBroker {
    private static final DockerImageName IMAGE = DockerImageName.parse("rabbitmq:4.1-management-alpine");
    private static final RabbitMQContainer RABBITMQ = new RabbitMQContainer(IMAGE);

    private RabbitMqIntegrationBroker() {
    }

    public static String host() {
        start();
        return RABBITMQ.getHost();
    }

    public static int amqpPort() {
        start();
        return RABBITMQ.getAmqpPort();
    }

    public static String username() {
        start();
        return RABBITMQ.getAdminUsername();
    }

    public static String password() {
        start();
        return RABBITMQ.getAdminPassword();
    }

    private static void start() {
        if (!RABBITMQ.isRunning()) {
            synchronized (RabbitMqIntegrationBroker.class) {
                if (!RABBITMQ.isRunning()) RABBITMQ.start();
            }
        }
    }
}
