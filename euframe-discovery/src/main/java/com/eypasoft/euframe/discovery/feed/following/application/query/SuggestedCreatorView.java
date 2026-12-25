package com.eypasoft.euframe.discovery.feed.following.application.query;

/** 推荐关注的一位创作者。works、likes 是近一年公开作品的统计，用于卡片上的「作品 · 获赞」。 */
public record SuggestedCreatorView(
        String id,
        String displayName,
        String avatarUrl,
        String bio,
        int level,
        int works,
        long likes
) { }
