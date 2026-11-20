package com.eypasoft.euframe.forum.application.port.in;

import java.time.Instant;
import java.util.List;

/** 首页运营展示位的公开读取与编辑；展示位不赋予目标帖子的访问权限。 */
public interface ForumHighlightsUseCase {
    List<Highlight> listPublic();

    List<Slot> listSlots();

    List<Slot> replace(List<WriteSlot> slots, long editorId);

    record Highlight(String topicId, String title, String coverImage, String boardName, String recommendation) { }

    record Slot(int position, String topicId, String title, String coverImage, boolean available,
                String recommendation, boolean enabled, Instant startsAt, Instant endsAt, long version) { }

    record WriteSlot(int position, Long topicId, String recommendation, boolean enabled,
                     Instant startsAt, Instant endsAt, long version) { }
}
