package com.eypasoft.euframe.forum.application.port.out;

import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.Highlight;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.Slot;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.WriteSlot;

import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface ForumHighlightStore {
    List<Highlight> listPublic();

    List<Slot> listSlots(boolean forUpdate);

    Set<Long> availableTopics(Collection<Long> ids);

    void update(WriteSlot slot, long editorId);
}
