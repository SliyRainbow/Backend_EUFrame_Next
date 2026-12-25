package com.eypasoft.euframe.discovery.feed.following.application.port.in;

import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;

import java.util.Objects;

/**
 * 关注动态的查看者：由入站适配器从登录态解析好再传进来。
 *
 * @param contentRating 作品的分级上限（经 GetViewerContentRatingUseCase 解析）
 * @param forumViewer   论坛的阅读能力（VIP 版块、版主）
 */
public record FollowingViewer(long userId, ContentRating contentRating, ForumSearchViewer forumViewer) {
    public FollowingViewer {
        Objects.requireNonNull(contentRating, "contentRating");
        Objects.requireNonNull(forumViewer, "forumViewer");
    }
}
