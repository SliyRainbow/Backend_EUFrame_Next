package com.eypasoft.euframe.content.domain.model;

public record ArticleStatistics(long views, long likes, long comments, long favorites) {
    public ArticleStatistics {
        if (views < 0 || likes < 0 || comments < 0 || favorites < 0) {
            throw new IllegalArgumentException("article statistics must not be negative");
        }
    }
}
