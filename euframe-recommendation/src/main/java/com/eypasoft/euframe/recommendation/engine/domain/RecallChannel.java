package com.eypasoft.euframe.recommendation.engine.domain;

/**
 * 召回的来源。一部作品可以被多路同时召回，排序时各路分数加权相加；推荐理由从召回它的几路里挑一路说
 * （见 {@link RecommendationReason}）。枚举名也是线上指标表 recommendation.home_feed_daily_stat.reason
 * 的取值（由约束 ck_home_feed_daily_stat_reason 列出），增删改名要带一条迁移。
 */
public enum RecallChannel {
    /** 标签贴合兴趣画像（基于内容） */
    INTEREST,
    /** 和他互动过的作品被同一批人互动过（物品协同过滤） */
    SIMILAR,
    /** 标题与他互动过的作品相近：多半是同一系列的续集、新一话。还没什么人看过的新作，协同过滤够不着，靠它 */
    TITLE,
    /** 关注的人近期发布的 */
    FOLLOWING,
    /** 全站热度前列 */
    TRENDING,
    /** 近期新发布的：给新作品曝光的机会（新品冷启动） */
    FRESH,
    /** 从完整可见目录轮换探索，覆盖尚未积累热度的作品。 */
    DISCOVERY;

    /** 画像之外的两路：只被它们召回的作品是「探索」候选，重排时专门留位置给它们，防止越推越窄。 */
    public boolean isExploration() {
        return this == TRENDING || this == FRESH || this == DISCOVERY;
    }
}
