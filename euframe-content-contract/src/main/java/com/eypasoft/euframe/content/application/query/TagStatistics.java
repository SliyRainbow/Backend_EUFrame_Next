package com.eypasoft.euframe.content.application.query;

import java.util.Map;

/**
 * 全站公开作品的标签分布：corpusSize 部作品里，每个标签出现在几部上（文档频率）。
 * 画像拿它当基准——一个标签在某人喜欢的作品里比全站常见得多，才说明他真喜欢这个。
 */
public record TagStatistics(int corpusSize, Map<Long, Integer> documentFrequency) {
    public TagStatistics {
        if (corpusSize < 0) throw new IllegalArgumentException("corpusSize");
        documentFrequency = documentFrequency == null ? Map.of() : Map.copyOf(documentFrequency);
    }

    public int frequencyOf(long tagId) {
        return documentFrequency.getOrDefault(tagId, 0);
    }
}
