package com.eypasoft.euframe.recommendation.engine.domain;

/**
 * 一部候选在相似、标题相近这两路里的分数，以及它的锚点：贡献最多的那部种子（他互动过的作品）。
 * 推荐理由「看过《某某》的人也在看」里的某某就是它。
 */
public record AnchoredScore(double score, long anchorId) { }
