package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 多样性重排（打散）：从高分往下贪心地挑，挑的时候守三条规则——
 * <ul>
 *   <li>同一作者：任意连续 {@value #AUTHOR_WINDOW} 位里最多 1 部；</li>
 *   <li>同一类型：任意连续 {@value #TYPE_WINDOW} 位里最多 {@value #TYPE_LIMIT} 部；</li>
 *   <li>每 {@value #EXPLORATION_EVERY} 位留 1 位给探索候选（只被热门、新作召回的）：
 *       画像之外也要看到一些，防止越推越窄。</li>
 * </ul>
 * 挑不出满足规则的就放宽，取剩下里分最高的：宁可规则让步，也不丢候选、不留空位。
 */
public final class DiversityReranker {
    static final int AUTHOR_WINDOW = 4;
    static final int TYPE_WINDOW = 5;
    static final int TYPE_LIMIT = 4;
    static final int EXPLORATION_EVERY = 6;

    /** @param ranked 按分数从高到低排好的候选 */
    public List<RankedCandidate> rerank(List<RankedCandidate> ranked, int limit) {
        List<RankedCandidate> remaining = new ArrayList<>(ranked);
        List<RankedCandidate> placed = new ArrayList<>(Math.min(limit, ranked.size()));
        boolean diversifyTypes = ranked.stream().map(RankedCandidate::type).distinct().limit(2).count() > 1;
        while (placed.size() < limit && !remaining.isEmpty()) {
            boolean explorationSlot = placed.size() % EXPLORATION_EVERY == EXPLORATION_EVERY - 1;
            int index = explorationSlot ? firstFitting(remaining, placed, true, diversifyTypes) : -1;
            if (index < 0) index = firstFitting(remaining, placed, false, diversifyTypes);
            // 类型候选不足时先放宽类型限制，保留作者多样性。
            if (index < 0 && diversifyTypes) index = firstFitting(remaining, placed, false, false);
            placed.add(remaining.remove(Math.max(index, 0)));
        }
        return List.copyOf(placed);
    }

    private static int firstFitting(List<RankedCandidate> remaining, List<RankedCandidate> placed,
                                    boolean explorationOnly, boolean diversifyTypes) {
        for (int index = 0; index < remaining.size(); index++) {
            RankedCandidate candidate = remaining.get(index);
            if (explorationOnly && !candidate.exploration()) continue;
            if (fits(candidate, placed, diversifyTypes)) return index;
        }
        return -1;
    }

    private static boolean fits(RankedCandidate candidate, List<RankedCandidate> placed, boolean diversifyTypes) {
        int end = placed.size();
        for (int index = Math.max(0, end - (AUTHOR_WINDOW - 1)); index < end; index++) {
            if (placed.get(index).authorId() == candidate.authorId()) return false;
        }
        if (!diversifyTypes) return true;
        int sameType = 0;
        for (int index = Math.max(0, end - (TYPE_WINDOW - 1)); index < end; index++) {
            if (placed.get(index).type() == candidate.type()) sameType++;
        }
        return sameType < TYPE_LIMIT;
    }
}
