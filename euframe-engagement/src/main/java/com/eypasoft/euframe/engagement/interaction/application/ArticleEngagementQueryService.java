package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery;
import com.eypasoft.euframe.engagement.interaction.application.port.out.EngagementSignalPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

@Service
public class ArticleEngagementQueryService implements ArticleEngagementQuery {
    private final EngagementSignalPort signals;

    public ArticleEngagementQueryService(EngagementSignalPort signals) {
        this.signals = signals;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Engagement> recentEngagements(long userId, int limit) {
        if (userId <= 0 || limit <= 0) return List.of();
        return signals.findRecentEngagements(userId, Math.min(limit, MAX_LIMIT));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CoEngagement> coEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit) {
        if (seedArticleIds == null || seedArticleIds.isEmpty() || perSeedLimit <= 0) return List.of();
        List<Long> seeds = seedArticleIds.stream().filter(Objects::nonNull).distinct().limit(MAX_SEEDS).toList();
        if (seeds.isEmpty()) return List.of();
        return signals.findCoEngagements(seeds, viewerId, Math.min(perSeedLimit, MAX_PER_SEED));
    }
}
