package com.eypasoft.euframe.content.application.query;

/** 创作者在内容侧的概况：统计窗口内的公开作品数、累计播放与获赞。 */
public record ContentCreatorView(long authorId, int works, long views, long likes) { }
