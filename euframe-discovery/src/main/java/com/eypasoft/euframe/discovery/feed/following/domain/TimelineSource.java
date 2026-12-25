package com.eypasoft.euframe.discovery.feed.following.domain;

/**
 * 关注动态里一条记录的出处。
 *
 * <p>声明顺序就是同一时刻两条记录的先后（作品在前、帖子在后），它是游标语义的一部分：
 * 调换顺序会让用户手里已经拿到的游标翻页时漏掉或重复同一时刻的记录。</p>
 */
public enum TimelineSource {
    CONTENT,
    FORUM_TOPIC
}
