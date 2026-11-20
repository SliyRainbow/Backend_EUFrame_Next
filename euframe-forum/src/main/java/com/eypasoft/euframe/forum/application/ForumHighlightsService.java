package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumHighlightStore;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class ForumHighlightsService implements ForumHighlightsUseCase {
    private final ForumHighlightStore store;
    private final ForumModerationAuditPort audit;

    public ForumHighlightsService(ForumHighlightStore store, ForumModerationAuditPort audit) {
        this.store = store;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Highlight> listPublic() { return store.listPublic(); }

    @Override
    @Transactional(readOnly = true)
    public List<Slot> listSlots() { return store.listSlots(false); }

    @Override
    @Transactional
    public List<Slot> replace(List<WriteSlot> slots, long editorId) {
        if (editorId <= 0) throw new BusinessException(401, "请先登录");
        List<WriteSlot> normalized = validate(slots);
        List<Slot> current = store.listSlots(true);
        if (current.size() != 5) throw new IllegalStateException("Forum highlight slots are missing");
        Set<Long> changedTopics = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            WriteSlot next = normalized.get(i);
            Slot previous = current.get(i);
            if (next.version() != previous.version()) {
                throw new BusinessException(409, "forum.highlight.conflict", "首页精选已被更新，请重新加载后编辑");
            }
            if (next.topicId() != null && (!Objects.equals(next.topicId().toString(), previous.topicId())
                    || next.enabled() && !previous.enabled())) changedTopics.add(next.topicId());
        }
        if (!store.availableTopics(changedTopics).containsAll(changedTopics)) {
            throw new BusinessException(400, "forum.highlight.unavailable", "请选择公开版块内已发布且公开可读的帖子");
        }
        for (int i = 0; i < 5; i++) {
            WriteSlot slot = normalized.get(i);
            store.update(slot, editorId);
            String target = slot.topicId() == null ? current.get(i).topicId() : slot.topicId().toString();
            if (target != null) audit.append("TOPIC", Long.parseLong(target), editorId,
                    "HOME_HIGHLIGHT", "position=" + slot.position() + ";enabled=" + slot.enabled());
        }
        return store.listSlots(false);
    }

    private static List<WriteSlot> validate(List<WriteSlot> slots) {
        if (slots == null || slots.size() != 5) throw invalid();
        Set<Long> topics = new HashSet<>();
        List<WriteSlot> result = new ArrayList<>(5);
        for (int i = 0; i < 5; i++) {
            WriteSlot slot = slots.get(i);
            if (slot == null || slot.position() != i + 1 || slot.version() < 0
                    || slot.recommendation() == null || slot.recommendation().length() > 160
                    || slot.topicId() != null && (slot.topicId() <= 0 || !topics.add(slot.topicId()))
                    || slot.enabled() && slot.topicId() == null
                    || slot.startsAt() != null && slot.endsAt() != null && !slot.endsAt().isAfter(slot.startsAt())) throw invalid();
            result.add(new WriteSlot(slot.position(), slot.topicId(), slot.recommendation().strip(),
                    slot.enabled(), slot.startsAt(), slot.endsAt(), slot.version()));
        }
        return List.copyOf(result);
    }

    private static BusinessException invalid() {
        return new BusinessException(400, "forum.highlight.invalid", "请检查展示位、重复帖子、推荐语长度及展示时间");
    }
}
