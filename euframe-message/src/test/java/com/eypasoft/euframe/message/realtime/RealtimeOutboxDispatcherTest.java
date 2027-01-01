package com.eypasoft.euframe.message.realtime;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RealtimeOutboxDispatcherTest {
    private final RealtimeOutboxService outbox = mock(RealtimeOutboxService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final RealtimeOutboxDispatcher dispatcher = new RealtimeOutboxDispatcher(
            outbox, rabbit, JsonMapper.builder().build(), Duration.ofMillis(100));

    @Test
    @SuppressWarnings("unchecked")
    void publishesTheWholeBatchBeforeWaitingForAnyConfirmation() {
        var records = IntStream.range(0, 100).mapToObj(i -> record()).toList();
        when(outbox.claimBatch(100)).thenReturn(records);
        List<CorrelationData> sent = new ArrayList<>();
        doAnswer(call -> {
            sent.add(call.getArgument(3));
            if (sent.size() == records.size()) sent.forEach(c ->
                    c.getFuture().complete(new CorrelationData.Confirm(true, null)));
            return null;
        }).when(rabbit).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));

        dispatcher.dispatch();

        ArgumentCaptor<List<RealtimeOutboxService.OutboxRecord>> publishedCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RealtimeOutboxService.FailedOutboxRecord>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(outbox, times(1)).settleBatch(publishedCaptor.capture(), failedCaptor.capture());
        verify(outbox, never()).markPublished(any());
        verify(outbox, never()).markFailed(any(), any());
        assertThat(publishedCaptor.getValue()).containsExactlyElementsOf(records);
        assertThat(failedCaptor.getValue()).isEmpty();
        assertThat(dispatcher.hasWork()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void allUnconfirmedMessagesShareOneDeadlineAndLateAckCannotPublishThem() {
        var records = IntStream.range(0, 100).mapToObj(i -> record()).toList();
        when(outbox.claimBatch(100)).thenReturn(records);
        List<CorrelationData> sent = new ArrayList<>();
        doAnswer(call -> {
            sent.add(call.getArgument(3));
            return null;
        })
                .when(rabbit).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));

        assertTimeoutPreemptively(Duration.ofSeconds(3), dispatcher::dispatch);
        sent.forEach(c -> c.getFuture().complete(new CorrelationData.Confirm(true, null)));

        ArgumentCaptor<List<RealtimeOutboxService.OutboxRecord>> publishedCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RealtimeOutboxService.FailedOutboxRecord>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(outbox, times(1)).settleBatch(publishedCaptor.capture(), failedCaptor.capture());
        verify(outbox, never()).markPublished(any());
        verify(outbox, never()).markFailed(any(), any());
        assertThat(publishedCaptor.getValue()).isEmpty();
        assertThat(failedCaptor.getValue()).extracting(RealtimeOutboxService.FailedOutboxRecord::record)
                .containsExactlyElementsOf(records);
        assertThat(dispatcher.hasWork()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void preservesSuccessfulAcksWhenAnotherMessageIsNackedOrReturned() {
        var ok = record();
        var nack = record();
        var returned = record();
        when(outbox.claimBatch(100)).thenReturn(List.of(ok, nack, returned));
        doAnswer(call -> {
            RealtimeEvent event = call.getArgument(2);
            CorrelationData correlation = call.getArgument(3);
            if (event.eventId().equals(returned.id())) correlation.setReturned(new ReturnedMessage(
                    new Message(new byte[0]), 312, "NO_ROUTE", "exchange", "routing"));
            correlation.getFuture().complete(new CorrelationData.Confirm(!event.eventId().equals(nack.id()), null));
            return null;
        }).when(rabbit).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));

        dispatcher.dispatch();

        ArgumentCaptor<List<RealtimeOutboxService.OutboxRecord>> publishedCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RealtimeOutboxService.FailedOutboxRecord>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(outbox, times(1)).settleBatch(publishedCaptor.capture(), failedCaptor.capture());
        verify(outbox, never()).markPublished(any());
        verify(outbox, never()).markFailed(any(), any());
        assertThat(publishedCaptor.getValue()).containsExactly(ok);
        assertThat(failedCaptor.getValue()).extracting(RealtimeOutboxService.FailedOutboxRecord::record)
                .containsExactly(nack, returned);
        assertThat(dispatcher.hasWork()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void mixedHundredEventBatchSettlesConfirmedNackedReturnedAndTimedOutInOneCall() {
        var records = IntStream.range(0, 100).mapToObj(i -> record()).toList();
        var confirmed = records.subList(0, 70);
        var nacked = records.subList(70, 80);
        var returned = records.subList(80, 90);
        var timedOut = records.subList(90, 100);
        when(outbox.claimBatch(100)).thenReturn(records);
        doAnswer(call -> {
            RealtimeEvent event = call.getArgument(2);
            CorrelationData correlation = call.getArgument(3);
            if (confirmed.stream().anyMatch(r -> r.id().equals(event.eventId()))) {
                correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            } else if (nacked.stream().anyMatch(r -> r.id().equals(event.eventId()))) {
                correlation.getFuture().complete(new CorrelationData.Confirm(false, "nack"));
            } else if (returned.stream().anyMatch(r -> r.id().equals(event.eventId()))) {
                correlation.setReturned(new ReturnedMessage(
                        new Message(new byte[0]), 312, "NO_ROUTE", "exchange", "routing"));
                correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            }
            return null;
        }).when(rabbit).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));

        dispatcher.dispatch();

        ArgumentCaptor<List<RealtimeOutboxService.OutboxRecord>> publishedCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RealtimeOutboxService.FailedOutboxRecord>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(outbox, times(1)).settleBatch(publishedCaptor.capture(), failedCaptor.capture());
        assertThat(publishedCaptor.getValue()).containsExactlyElementsOf(confirmed);
        assertThat(failedCaptor.getValue()).hasSize(30);
        assertThat(failedCaptor.getValue()).extracting(RealtimeOutboxService.FailedOutboxRecord::record)
                .containsExactlyElementsOf(records.subList(70, 100));
        assertThat(dispatcher.hasWork()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void connectionFailureStopsTheSendLoopAndSchedulesEveryUnsentRecordForRetry() {
        var records = List.of(record(), record(), record());
        when(outbox.claimBatch(100)).thenReturn(records);
        doThrow(new IllegalStateException("connection failed")).when(rabbit)
                .convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));
        dispatcher.dispatch();
        verify(rabbit, times(1)).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));
        ArgumentCaptor<List<RealtimeOutboxService.OutboxRecord>> publishedCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RealtimeOutboxService.FailedOutboxRecord>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(outbox, times(1)).settleBatch(publishedCaptor.capture(), failedCaptor.capture());
        verify(outbox, never()).markFailed(any(), any());
        assertThat(publishedCaptor.getValue()).isEmpty();
        assertThat(failedCaptor.getValue()).extracting(RealtimeOutboxService.FailedOutboxRecord::record)
                .containsExactlyElementsOf(records);
        assertThat(dispatcher.hasWork()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void midBatchSendFailureStopsFurtherSendsAndSettlesConfirmedAndUnsentTogether() {
        var first = record();
        var second = record();
        var third = record();
        when(outbox.claimBatch(100)).thenReturn(List.of(first, second, third));
        doAnswer(call -> {
            RealtimeEvent event = call.getArgument(2);
            CorrelationData correlation = call.getArgument(3);
            if (event.eventId().equals(first.id())) {
                correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
                return null;
            }
            throw new IllegalStateException("broker disconnected");
        }).when(rabbit).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));

        dispatcher.dispatch();

        verify(rabbit, times(2)).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));
        ArgumentCaptor<List<RealtimeOutboxService.OutboxRecord>> publishedCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RealtimeOutboxService.FailedOutboxRecord>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(outbox, times(1)).settleBatch(publishedCaptor.capture(), failedCaptor.capture());
        assertThat(publishedCaptor.getValue()).containsExactly(first);
        assertThat(failedCaptor.getValue()).extracting(RealtimeOutboxService.FailedOutboxRecord::record)
                .containsExactly(second, third);
        assertThat(dispatcher.hasWork()).isFalse();
    }

    @Test
    void settlementFailureResetsBusySignalAndDoesNotStopFutureTicks() {
        var first = record();
        when(outbox.claimBatch(100)).thenReturn(List.of(first)).thenReturn(List.of());
        doAnswer(call -> {
            CorrelationData correlation = call.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(any(String.class), any(String.class), any(RealtimeEvent.class), any(CorrelationData.class));
        doThrow(new IllegalStateException("db unavailable")).when(outbox).settleBatch(anyList(), anyList());

        dispatcher.dispatch();
        assertThat(dispatcher.hasWork()).isFalse();

        dispatcher.dispatch();
        verify(outbox, times(2)).claimBatch(100);
    }

    @Test
    void concurrentTicksDoNotClaimMoreWorkWhileAPublishIsRunning() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(outbox.claimBatch(100)).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(2, TimeUnit.SECONDS)) throw new IllegalStateException("test release timed out");
            return List.of();
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(dispatcher::dispatch);
            try {
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                dispatcher.dispatch();
                verify(outbox, times(1)).claimBatch(100);
            } finally { release.countDown(); }
            first.get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void databaseFailureResetsTheBusySignalAndDoesNotStopFutureTicks() {
        when(outbox.claimBatch(100)).thenThrow(new IllegalStateException("offline")).thenReturn(List.of());
        dispatcher.dispatch();
        assertThat(dispatcher.hasWork()).isFalse();
        dispatcher.dispatch();
        verify(outbox, times(2)).claimBatch(100);
    }

    private static RealtimeOutboxService.OutboxRecord record() {
        return new RealtimeOutboxService.OutboxRecord(UUID.randomUUID(), RealtimeEventConsumer.DANMAKU_CREATED, "{}", 1);
    }
}
