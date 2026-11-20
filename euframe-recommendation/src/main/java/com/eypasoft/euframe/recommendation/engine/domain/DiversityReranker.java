package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 多样性重排：按分数依次选择，兼顾作者分布、内容类型、新发现和重访机会。
 * <ul>
 *   <li>同一作者：任意连续 {@value #AUTHOR_WINDOW} 位里最多 1 部；</li>
 *   <li>同一类型：任意连续 {@value #TYPE_WINDOW} 位里最多 {@value #TYPE_LIMIT} 部；</li>
 *   <li>每 {@value #EXPLORATION_EVERY} 位优先选择目录探索候选，其次选择画像之外的候选；</li>
 *   <li>连续 {@value #FAMILIAR_WINDOW} 位优先只安排一部已有互动的作品，候选不足时放宽。</li>
 * </ul>
 * 无候选满足约束时按剩余分数选择，避免内容因多样性规则被移除。
 */
public final class DiversityReranker {
    static final int AUTHOR_WINDOW = 4;
    static final int TYPE_WINDOW = 5;
    static final int TYPE_LIMIT = 4;
    static final int EXPLORATION_EVERY = 6;
    static final int FAMILIAR_WINDOW = 6;

    /** @param ranked 按分数从高到低排好的候选 */
    public List<RankedCandidate> rerank(List<RankedCandidate> ranked, int limit) {
        List<RankedCandidate> remaining = new ArrayList<>(ranked);
        List<RankedCandidate> placed = new ArrayList<>(Math.min(limit, ranked.size()));
        boolean diversifyTypes = ranked.stream().map(RankedCandidate::type).distinct().limit(2).count() > 1;
        while (placed.size() < limit && !remaining.isEmpty()) {
            boolean explorationSlot = placed.size() % EXPLORATION_EVERY == EXPLORATION_EVERY - 1;
            int index = explorationSlot ? discoveryCandidate(remaining, placed, diversifyTypes) : -1;
            if (explorationSlot && index < 0) index = firstFitting(remaining, placed, true, diversifyTypes);
            if (index < 0) index = firstFitting(remaining, placed, false, diversifyTypes);
            // 类型候选不足时先放宽类型限制，保留作者多样性。
            if (index < 0 && diversifyTypes) index = firstFitting(remaining, placed, false, false);
            placed.add(remaining.remove(Math.max(index, 0)));
        }
        return List.copyOf(placed);
    }

    /** 探索位依据轮换优先级选择，避免再次被累计热度或兴趣分占满。 */
    private static int discoveryCandidate(List<RankedCandidate> remaining, List<RankedCandidate> placed,
                                           boolean diversifyTypes) {
        int selected = -1;
        double priority = 0;
        for (int index = 0; index < remaining.size(); index++) {
            RankedCandidate candidate = remaining.get(index);
            if (candidate.discoveryPriority() > priority && fits(candidate, placed, diversifyTypes)) {
                selected = index;
                priority = candidate.discoveryPriority();
            }
        }
        return selected;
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
        if (candidate.familiar()) {
            for (int index = Math.max(0, end - (FAMILIAR_WINDOW - 1)); index < end; index++) {
                if (placed.get(index).familiar()) return false;
            }
        }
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
