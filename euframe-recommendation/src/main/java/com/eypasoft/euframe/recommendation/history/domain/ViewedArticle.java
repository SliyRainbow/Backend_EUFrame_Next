package com.eypasoft.euframe.recommendation.history.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 历史里的一条：某人看过某部作品。
 *
 * @param viewDays 在几个不同的业务日里打开过——「回头看」比「看了一次」更能说明喜欢
 */
public record ViewedArticle(long articleId, Instant lastViewedAt, int viewDays) {
    public ViewedArticle {
        Objects.requireNonNull(lastViewedAt, "lastViewedAt");
        if (viewDays < 1) throw new IllegalArgumentException("viewDays");
    }

    public HistoryPosition position() {
        return new HistoryPosition(lastViewedAt, articleId);
    }
}
