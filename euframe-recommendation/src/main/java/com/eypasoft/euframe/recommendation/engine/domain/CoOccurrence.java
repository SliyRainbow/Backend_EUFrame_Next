package com.eypasoft.euframe.recommendation.engine.domain;

/**
 * 两部作品被同一批人碰过：物品协同过滤的原料（见 {@link ItemSimilarity}）。
 * 「碰过」可以是互动（点赞、评论，来自互动模块），也可以是浏览（本模块的浏览历史）。
 *
 * @param shared       两部都碰过的人数
 * @param seedUsers    碰过种子作品的人数
 * @param articleUsers 碰过候选作品的人数
 */
public record CoOccurrence(long seedArticleId, long articleId, int shared, int seedUsers, int articleUsers) { }
