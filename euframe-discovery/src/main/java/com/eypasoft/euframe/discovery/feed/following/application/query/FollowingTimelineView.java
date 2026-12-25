package com.eypasoft.euframe.discovery.feed.following.application.query;

import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;

import java.time.Instant;
import java.util.List;

public final class FollowingTimelineView {
    private FollowingTimelineView() { }

    /**
     * @param followingAnyone 查看者是否关注了任何（仍正常的）账号。列表为空时前端据此区分
     *                        「还没关注谁」和「关注的人最近没发东西」两种空态
     */
    public record Page(List<Entry> items, String nextCursor, boolean hasMore, boolean followingAnyone) {
        public Page {
            items = List.copyOf(items);
        }

        public static Page empty(boolean followingAnyone) {
            return new Page(List.of(), null, false, followingAnyone);
        }
    }

    /**
     * 一条动态。kind 决定 content、topic 哪一个有值，另一个恒为 null；卡片投影原样沿用各来源模块的契约视图。
     *
     * <p>查看者状态随条目下发，底栏按钮不必再逐条去问：作品能点赞（liked），帖子能收藏（favorited）——
     * 论坛没有点赞，这里也不造一个。两个标志只对各自的 kind 有意义，另一个恒为 false。</p>
     */
    public record Entry(
            TimelineSource kind,
            Instant publishedAt,
            ContentFeedView.Item content,
            ForumTopicCardView topic,
            boolean liked,
            boolean favorited
    ) {
        public static Entry ofContent(ContentFeedView.Item content, boolean liked) {
            return new Entry(TimelineSource.CONTENT, content.publishedAt(), content, null, liked, false);
        }

        public static Entry ofTopic(ForumTopicCardView topic, boolean favorited) {
            return new Entry(TimelineSource.FORUM_TOPIC, topic.publishedAt(), null, topic, false, favorited);
        }
    }
}
