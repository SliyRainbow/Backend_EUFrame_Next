package com.eypasoft.euframe.recommendation.history.application.port.in;

import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;

import java.util.List;

/** 推荐画像要的「最近看过什么」：按最近浏览时间倒序。 */
public interface RecentViewsQuery {

    int MAX_LIMIT = 500;

    List<ViewedArticle> recentViews(long userId, int limit);
}
