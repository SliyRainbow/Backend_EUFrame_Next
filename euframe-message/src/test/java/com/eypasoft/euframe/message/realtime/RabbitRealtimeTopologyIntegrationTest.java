package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.realtime.config.RealtimeRabbitConfig;
import com.eypasoft.euframe.testsupport.RabbitMqIntegrationBroker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory.ConfirmType;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class RabbitRealtimeTopologyIntegrationTest {
    private static final CachingConnectionFactory CONNECTION_FACTORY = connectionFactory();
    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder().findAndAddModules().build();
    private static final RabbitTemplate RABBIT = rabbitTemplate();

    @BeforeAll
    static void declareTopology() {
        RabbitAdmin admin = new RabbitAdmin(CONNECTION_FACTORY);
        Declarables topology = new RealtimeRabbitConfig().realtimeMessagingDeclarables();
        for (Declarable declarable : topology.getDeclarables()) {
            if (declarable instanceof Exchange exchange) admin.declareExchange(exchange);
            if (declarable instanceof Queue queue) admin.declareQueue(queue);
            if (declarable instanceof Binding binding) admin.declareBinding(binding);
        }
        admin.purgeQueue(RealtimeMessagingTopology.QUEUE, false);
        admin.purgeQueue(RealtimeMessagingTopology.DEAD_LETTER_QUEUE, false);
    }

    @AfterAll
    static void closeConnectionFactory() {
        CONNECTION_FACTORY.destroy();
    }

    @BeforeEach
    void purgeTestQueues() {
        RabbitAdmin admin = new RabbitAdmin(CONNECTION_FACTORY);
        admin.purgeQueue(RealtimeMessagingTopology.QUEUE, false);
        admin.purgeQueue(RealtimeMessagingTopology.DEAD_LETTER_QUEUE, false);
    }

    @Test
    void dispatcherPublishesDatabaseEventsOnlyAfterRealBrokerConfirms() {
        var source = com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase.dataSource();
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        var outbox = new RealtimeOutboxService(
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source), OBJECT_MAPPER);
        UUID id = outbox.enqueue("TEST", "broker-roundtrip", RealtimeEventConsumer.DANMAKU_CREATED,
                java.util.Map.of("episodeId", 7));
        try {
            new RealtimeOutboxDispatcher(outbox, RABBIT, OBJECT_MAPPER, Duration.ofSeconds(5)).dispatch();
            assertThat(jdbc.queryForObject("SELECT status FROM message.outbox_event WHERE id = ?",
                    String.class, id)).isEqualTo("PUBLISHED");
            Object received = RABBIT.receiveAndConvert(RealtimeMessagingTopology.QUEUE, 5000);
            assertThat(received).isInstanceOf(RealtimeEvent.class);
            assertThat(((RealtimeEvent) received).eventId()).isEqualTo(id);
        } finally {
            jdbc.update("DELETE FROM message.outbox_event WHERE id = ?", id);
        }
    }

    @Test
    void routesRealtimeEventAndReceivesPublisherConfirm() throws Exception {
        UUID eventId = UUID.randomUUID();
        RealtimeEvent event = new RealtimeEvent(
                eventId,
                RealtimeEventConsumer.DANMAKU_CREATED,
                OBJECT_MAPPER.readTree("{\"episodeId\":7,\"danmaku\":{\"content\":\"integration\"}}")
        );

        org.springframework.amqp.rabbit.connection.CorrelationData correlation =
                new org.springframework.amqp.rabbit.connection.CorrelationData(eventId.toString());
        RABBIT.convertAndSend(
                RealtimeMessagingTopology.EXCHANGE,
                RealtimeMessagingTopology.ROUTING_KEY,
                event,
                correlation
        );

        assertThat(correlation.getFuture().get().isAck()).isTrue();
        assertThat(correlation.getReturned()).isNull();
        Object received = RABBIT.receiveAndConvert(RealtimeMessagingTopology.QUEUE, 5_000);
        assertThat(received).isInstanceOf(RealtimeEvent.class);
        assertThat(((RealtimeEvent) received).eventId()).isEqualTo(eventId);
    }

    @Test
    void rejectedMessageIsDeadLetteredWithoutRequeue() throws Exception {
        RealtimeEvent event = new RealtimeEvent(
                UUID.randomUUID(),
                "UNSUPPORTED_EVENT",
                OBJECT_MAPPER.createObjectNode()
        );
        RABBIT.convertAndSend(
                RealtimeMessagingTopology.EXCHANGE,
                RealtimeMessagingTopology.ROUTING_KEY,
                event
        );

        try (Channel channel = CONNECTION_FACTORY.createConnection().getDelegate().createChannel()) {
            GetResponse delivery = channel.basicGet(RealtimeMessagingTopology.QUEUE, false);
            assertThat(delivery).isNotNull();
            channel.basicReject(delivery.getEnvelope().getDeliveryTag(), false);
        }

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(RABBIT.receive(RealtimeMessagingTopology.DEAD_LETTER_QUEUE, 250)).isNotNull());
    }

    private static CachingConnectionFactory connectionFactory() {
        CachingConnectionFactory factory = new CachingConnectionFactory(
                RabbitMqIntegrationBroker.host(), RabbitMqIntegrationBroker.amqpPort());
        factory.setUsername(RabbitMqIntegrationBroker.username());
        factory.setPassword(RabbitMqIntegrationBroker.password());
        factory.setPublisherConfirmType(ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        return factory;
    }

    private static RabbitTemplate rabbitTemplate() {
        RabbitTemplate template = new RabbitTemplate(CONNECTION_FACTORY);
        template.setMandatory(true);
        template.setMessageConverter(new RealtimeRabbitConfig().rabbitMessageConverter(OBJECT_MAPPER));
        return template;
    }
}
