package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 多路召回合并后的候选池：每部作品在各路的原始分数；同一路重复召回同一部取较高的分。
 * 相似、标题相近两路还记着锚点（{@link AnchoredScore}），推荐理由要提到它。
 */
public final class CandidatePool {
    private final Map<Long, EnumMap<RecallChannel, Recalled>> recalled = new LinkedHashMap<>();

    public void add(RecallChannel channel, long articleId, double score) {
        put(channel, articleId, new Recalled(score, null));
    }

    public void add(RecallChannel channel, long articleId, AnchoredScore score) {
        put(channel, articleId, new Recalled(score.score(), score.anchorId()));
    }

    private void put(RecallChannel channel, long articleId, Recalled recall) {
        if (!Double.isFinite(recall.score())) return;
        recalled.computeIfAbsent(articleId, ignored -> new EnumMap<>(RecallChannel.class))
                .merge(channel, recall, (kept, added) -> added.score() > kept.score() ? added : kept);
    }

    public void removeAll(Collection<Long> articleIds) {
        articleIds.forEach(recalled::remove);
    }

    public Set<Long> articleIds() {
        return Collections.unmodifiableSet(recalled.keySet());
    }

    /** 这部作品被哪几路召回、各几分；不在池里时为空。 */
    public Map<RecallChannel, Double> scoresOf(long articleId) {
        EnumMap<RecallChannel, Recalled> channels = recalled.get(articleId);
        if (channels == null) return Map.of();
        Map<RecallChannel, Double> scores = new EnumMap<>(RecallChannel.class);
        channels.forEach((channel, recall) -> scores.put(channel, recall.score()));
        return scores;
    }

    /** 这部作品在这一路的锚点；这一路不带锚点、或没召回它时为 null。 */
    public Long anchorOf(long articleId, RecallChannel channel) {
        EnumMap<RecallChannel, Recalled> channels = recalled.get(articleId);
        Recalled recall = channels == null ? null : channels.get(channel);
        return recall == null ? null : recall.anchorId();
    }

    public boolean isEmpty() {
        return recalled.isEmpty();
    }

    private record Recalled(double score, Long anchorId) { }
}
