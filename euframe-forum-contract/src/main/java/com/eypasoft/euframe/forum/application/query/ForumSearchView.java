package com.eypasoft.euframe.forum.application.query;

import java.time.Instant;

/** 论坛搜索结果投影。作者信息在论坛模块内解析，搜索卡片自足渲染。 */
public final class ForumSearchView {
    private ForumSearchView() { }

    public record Item(
            long id,
            String boardSlug,
            String boardName,
            String title,
            String excerpt,
            long authorId,
            String authorNickname,
            String authorAvatar,
            long viewCount,
            long replyCount,
            Instant lastReplyAt,
            Instant createdAt
    ) { }
}
