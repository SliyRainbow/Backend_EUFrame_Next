package com.eypasoft.euframe.content.api.query;

/**
 * 公开创作者主页作品列表的排序口径。
 */
public enum AuthorWorkSort {
    /** 最新发布时间倒序。 */
    LATEST,
    /** 浏览量倒序，同量按最新发布时间倒序。 */
    VIEWS,
    /** 点赞数倒序，同赞按最新发布时间倒序。 */
    LIKES
}
