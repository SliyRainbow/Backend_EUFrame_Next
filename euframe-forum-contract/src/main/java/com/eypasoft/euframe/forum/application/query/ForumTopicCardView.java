package com.eypasoft.euframe.forum.application.query;

import java.time.Instant;
import java.util.List;

/**
 * 帖子卡片投影，供关注动态这类跨模块信息流渲染。
 *
 * <p>摘要与配图口径与论坛列表一致：帖子或所在版块不是公开阅读的，两者一律为空——
 * 受限正文不能借信息流漏出去。作者信息在论坛模块内解析，消费方拿到即可渲染。</p>
 */
public record ForumTopicCardView(
        String id,
        String boardSlug,
        String boardName,
        /** DISCUSSION / QUESTION */
        String type,
        boolean solved,
        String title,
        String excerpt,
        /** 正文里隐藏块之外的前几张图（最多 9 张），用于图文动态式的九宫格 */
        List<String> images,
        /** 摘要与配图是否因阅读权限没有下发：前端据此提示「进帖子查看」，而不是当成一篇没字的帖子 */
        boolean previewWithheld,
        String coverImage,
        /** 帖子自身的阅读权限（PUBLIC/SIGNIN/REPLY/VIP），卡片据此提示「登录/回复/VIP 可见」 */
        String viewAccess,
        Author author,
        List<Label> labels,
        long viewCount,
        long replyCount,
        long favoriteCount,
        Instant publishedAt
) {
    public ForumTopicCardView {
        images = List.copyOf(images);
        labels = List.copyOf(labels);
    }

    public record Author(String id, String displayName, String avatarUrl) { }

    /** kind：TOPIC（# 话题）或 TAG（普通标签）。 */
    public record Label(String id, String kind, String name) { }
}
