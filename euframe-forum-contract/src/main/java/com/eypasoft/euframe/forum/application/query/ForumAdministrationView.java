package com.eypasoft.euframe.forum.application.query;

import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/** 论坛管理端只读投影。字段自足（含作者昵称/目标摘要），避免管理台逐行回查。 */
public final class ForumAdministrationView {
    private ForumAdministrationView() { }

    public record BoardCategory(@JsonSerialize(using = ToStringSerializer.class) long id, String slug, String name, int sort,
                                long boardCount) { }

    public record Board(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            String slug,
            String name,
            String description,
            String icon,
            int sort,
            String status,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long categoryId,
            String categoryName,
            String viewAccess,
            String postAccess,
            long topicCount,
            long replyCount,
            long followCount,
            Instant lastActiveAt
    ) { }

    public record TopicItem(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            String title,
            String coverImage,
            String boardSlug,
            String boardName,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long authorId,
            String authorName,
            String type,
            String status,
            String pinnedScope,
            boolean featured,
            boolean locked,
            long viewCount,
            long replyCount,
            Instant createdAt,
            Instant lastReplyAt
    ) { }

}
