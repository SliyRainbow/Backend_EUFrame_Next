package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.util.List;

/** 帖子处置历史的分页读取端口。 */
public interface ForumTopicHistoryPort {
    long countTopicEvents(long topicId);

    List<TopicEvent> listTopicEvents(long topicId, long offset, int limit);

    record TopicEvent(long id, long operatorId, String action, String detail, Instant createdAt) { }
}
