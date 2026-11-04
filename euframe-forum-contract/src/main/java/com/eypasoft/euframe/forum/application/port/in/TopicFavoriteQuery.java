package com.eypasoft.euframe.forum.application.port.in;

import java.util.Collection;
import java.util.Set;

/** 查看者收藏了一批帖子里的哪几条：信息流按页批量取，每张卡片就地显示「已收藏」。 */
public interface TopicFavoriteQuery {

    /** 单次最多查询的帖子数，超出部分不查。 */
    int MAX_IDS = 100;

    Set<Long> favoritedTopicIds(long userId, Collection<Long> topicIds);
}
