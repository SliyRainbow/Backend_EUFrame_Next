package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.Slot;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.WriteSlot;
import com.eypasoft.euframe.forum.application.port.out.ForumHighlightStore;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForumHighlightsServiceTest {
    private final ForumHighlightStore store = mock(ForumHighlightStore.class);
    private final ForumModerationAuditPort audit = mock(ForumModerationAuditPort.class);
    private final ForumHighlightsService service = new ForumHighlightsService(store, audit);

    @Test
    void validatesTheWholeSetBeforeWritingAndRejectsRepeatedTopics() {
        var slots = empty();
        slots.set(0, write(1, 9L, 0));
        slots.set(1, write(2, 9L, 0));
        assertThatThrownBy(() -> service.replace(slots, 42)).isInstanceOf(BusinessException.class);
        slots.set(1, new WriteSlot(2, null, "", false, Instant.now(), Instant.EPOCH, 0));
        assertThatThrownBy(() -> service.replace(slots, 42)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.replace(empty(), 0)).isInstanceOf(BusinessException.class);
        verify(store, never()).update(any(), anyLong());
    }

    @Test
    void staleOrIneligibleSelectionsCannotOverwriteSlots() {
        when(store.listSlots(true)).thenReturn(IntStream.rangeClosed(1, 5)
                .mapToObj(i -> new Slot(i, null, null, null, false, "", false, null, null, 0)).toList());
        var slots = empty();
        slots.set(0, write(1, 9L, 1));
        assertThatThrownBy(() -> service.replace(slots, 42)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被更新");
        slots.set(0, write(1, 9L, 0));
        when(store.availableTopics(Set.of(9L))).thenReturn(Set.of());
        assertThatThrownBy(() -> service.replace(slots, 42)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("公开");
        verify(store, never()).update(any(), anyLong());
    }

    private static ArrayList<WriteSlot> empty() {
        return new ArrayList<>(IntStream.rangeClosed(1, 5).mapToObj(i -> new WriteSlot(i, null, "", false, null, null, 0)).toList());
    }

    private static WriteSlot write(int position, Long topic, long version) {
        return new WriteSlot(position, topic, "推荐", true, null, null, version);
    }
}
