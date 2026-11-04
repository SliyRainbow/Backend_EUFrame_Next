package com.eypasoft.euframe.forum.application.query;

import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

/** 论坛搜索结果投影。作者信息在论坛模块内解析，搜索卡片自足渲染。 */
public final class ForumSearchView {
    private ForumSearchView() { }

    public record Item(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            String boardSlug,
            String boardName,
            String title,
            String excerpt,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long authorId,
            String authorNickname,
            String authorAvatar,
            long viewCount,
            long replyCount,
            Instant lastReplyAt,
            Instant createdAt
    ) { }
}
