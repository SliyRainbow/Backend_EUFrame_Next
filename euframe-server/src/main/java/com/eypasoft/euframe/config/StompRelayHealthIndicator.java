package com.eypasoft.euframe.config;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Reports the Spring relay's system connection independently of AMQP connectivity. */
@Component
public class StompRelayHealthIndicator implements HealthIndicator {
    private final AbstractBrokerMessageHandler relay;

    public StompRelayHealthIndicator(@Qualifier("stompBrokerRelayMessageHandler") AbstractBrokerMessageHandler relay) {
        this.relay = relay;
    }

    @Override
    public Health health() {
        return (relay.isBrokerAvailable() ? Health.up() : Health.down()).build();
    }
}
