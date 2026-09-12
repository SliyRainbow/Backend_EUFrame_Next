package com.eypasoft.euframe.message.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.eypasoft.euframe.common.utils.DistributedTaskLock;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

class RealtimeOutboxDispatcherTest {

    private final RealtimeOutboxService outbox = mock(RealtimeOutboxService.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final DistributedTaskLock taskLock = mock(DistributedTaskLock.class);
    private final RealtimeOutboxDispatcher dispatcher = new RealtimeOutboxDispatcher(
            outbox, rabbitTemplate, new ObjectMapper(), taskLock);

    RealtimeOutboxDispatcherTest() {
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(2)).run();
            return true;
        }).when(taskLock).tryRun(any(), any(), any(Runnable.class));
    }

    @Test
    void marksEventPublishedOnlyAfterBrokerAck() {
        RealtimeOutboxService.OutboxRecord record = record();
        when(outbox.claimBatch(100)).thenReturn(List.of(record));
        completePublishWith(new CorrelationData.Confirm(true, null), null);

        dispatcher.dispatch();

        verify(outbox).markPublished(record.id());
        verify(outbox, never()).markFailed(eq(record), any());
    }

    @Test
    void retriesWhenBrokerNacksEvent() {
        RealtimeOutboxService.OutboxRecord record = record();
        when(outbox.claimBatch(100)).thenReturn(List.of(record));
        completePublishWith(new CorrelationData.Confirm(false, "broker rejected"), null);

        dispatcher.dispatch();

        verify(outbox, never()).markPublished(record.id());
        verify(outbox).markFailed(eq(record), any(IllegalStateException.class));
    }

    @Test
    void retriesWhenMandatoryMessageIsReturnedAsUnroutable() {
        RealtimeOutboxService.OutboxRecord record = record();
        when(outbox.claimBatch(100)).thenReturn(List.of(record));
        ReturnedMessage returned = new ReturnedMessage(
                new Message(new byte[0]), 312, "NO_ROUTE",
                RealtimeMessagingTopology.EXCHANGE, RealtimeMessagingTopology.ROUTING_KEY);
        completePublishWith(new CorrelationData.Confirm(true, null), returned);

        dispatcher.dispatch();

        verify(outbox, never()).markPublished(record.id());
        verify(outbox).markFailed(eq(record), any(IllegalStateException.class));
    }

    private void completePublishWith(CorrelationData.Confirm confirm, ReturnedMessage returned) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            if (returned != null) correlation.setReturned(returned);
            correlation.getFuture().complete(confirm);
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq(RealtimeMessagingTopology.EXCHANGE),
                eq(RealtimeMessagingTopology.ROUTING_KEY),
                any(RealtimeEvent.class),
                any(CorrelationData.class));
    }

    private static RealtimeOutboxService.OutboxRecord record() {
        return new RealtimeOutboxService.OutboxRecord(
                UUID.randomUUID(), RealtimeEventConsumer.DANMAKU_CREATED, "{}", 1);
    }
}
