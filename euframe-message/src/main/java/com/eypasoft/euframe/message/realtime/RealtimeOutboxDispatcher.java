package com.eypasoft.euframe.message.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.eypasoft.euframe.common.utils.DistributedTaskLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class RealtimeOutboxDispatcher {

    private final RealtimeOutboxService outbox;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final DistributedTaskLock taskLock;
    private volatile int lastBatchSize;

    public RealtimeOutboxDispatcher(
            RealtimeOutboxService outbox,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            DistributedTaskLock taskLock
    ) {
        this.outbox = outbox;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.taskLock = taskLock;
    }

    public void dispatch() {
        if (!taskLock.tryRun("message:outbox-dispatch", java.time.Duration.ofMinutes(15), this::dispatchBatch)) {
            lastBatchSize = 0;
        }
    }

    private void dispatchBatch() {
        var records = outbox.claimBatch(100);
        lastBatchSize = records.size();
        for (RealtimeOutboxService.OutboxRecord record : records) {
            try {
                RealtimeEvent event = new RealtimeEvent(
                        record.id(),
                        record.eventType(),
                        objectMapper.readTree(record.payload())
                );
                CorrelationData correlation = new CorrelationData(record.id().toString());
                rabbitTemplate.convertAndSend(
                        RealtimeMessagingTopology.EXCHANGE,
                        RealtimeMessagingTopology.ROUTING_KEY,
                        event,
                        correlation
                );
                CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
                if (!confirm.isAck()) throw new IllegalStateException("RabbitMQ nack: " + confirm.getReason());
                if (correlation.getReturned() != null) {
                    throw new IllegalStateException("RabbitMQ returned unroutable message: "
                            + correlation.getReturned().getReplyText());
                }
                outbox.markPublished(record.id());
            } catch (Exception e) {
                log.warn("Realtime outbox publish failed eventId={} attempt={}", record.id(), record.attempts(), e);
                outbox.markFailed(record, e);
            }
        }
    }

    int lastBatchSize() {
        return lastBatchSize;
    }
}
