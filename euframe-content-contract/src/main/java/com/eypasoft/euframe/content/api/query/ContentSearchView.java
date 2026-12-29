package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ContentRating;

import java.time.Instant;
import java.util.List;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

public final class ContentSearchView {
    private ContentSearchView() { }

    /**
     * 作者展示信息（authorNickname / authorAvatar）由查询服务批量补齐，一页一次查询。
     *
     * <p>不能只给 authorId 让调用方各自去查：作者卡片是这份视图的每个消费方都要渲染的东西，
     * 少补一处就是一处「有作品、没作者」。nickname 已经过 昵称→用户名→用户{id} 的兜底，
     * 所以作者账号还在时它不为空；查不到作者（账号注销等）时两个字段都是 null。</p>
     */
    public record Item(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            @JsonSerialize(using = ToStringSerializer.class) long authorId,
            String authorNickname, String authorAvatar, String title, String summary, String coverUrl,
            ArticleType type, ArticleStatus status, ContentRating rating, List<String> tags, long viewCount,
            long likeCount, Instant createdAt, Instant updatedAt,
            Integer coverWidth, Integer coverHeight, ContentFeedView.PreviewView preview,
            long commentCount, long favoriteCount, Instant publishedAt
    ) {
        public Item { tags = List.copyOf(tags); }

        public Item(long id, long authorId, String authorNickname, String authorAvatar, String title, String summary, String coverUrl,
                    ArticleType type, ArticleStatus status, ContentRating rating, List<String> tags, long viewCount,
                    long likeCount, Instant createdAt, Instant updatedAt) {
            this(id, authorId, authorNickname, authorAvatar, title, summary, coverUrl, type, status, rating, tags,
                    viewCount, likeCount, createdAt, updatedAt, null, null, null, 0, 0, null);
        }
    }

    /**
     * 按查看者分级范围聚合出的热门内容标签项。
     */
    public record TrendingTag(
            @JsonSerialize(using = ToStringSerializer.class) long tagId,
            String name,
            long articleCount,
            double score
    ) {
    }
}
