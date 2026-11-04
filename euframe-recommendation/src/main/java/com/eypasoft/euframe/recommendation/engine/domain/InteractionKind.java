package com.eypasoft.euframe.recommendation.engine.domain;

/** 隐式反馈的种类，按反馈强度从弱到强排列。各自的权重见 {@link SignalWeights}。 */
public enum InteractionKind {
    /** 在详情页停留满几秒（浏览历史） */
    VIEW,
    /** 发过一条仍可见的评论 */
    COMMENT,
    LIKE,
    /** 收进了收藏夹 */
    FAVORITE
}
