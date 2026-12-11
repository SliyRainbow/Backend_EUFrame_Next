package com.eypasoft.euframe.content.application.query;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CreatorDashboardView {
    private CreatorDashboardView() { }

    public record Dashboard(
            Map<String, Long> statusCounts,
            Map<String, Long> publishedByType,
            Totals totals,
            List<Item> pendingItems,
            List<Item> recentItems,
            List<Item> topItems,
            Instant generatedAt
    ) {
        public Dashboard {
            statusCounts = Collections.unmodifiableMap(new LinkedHashMap<>(statusCounts));
            publishedByType = Collections.unmodifiableMap(new LinkedHashMap<>(publishedByType));
            pendingItems = List.copyOf(pendingItems);
            recentItems = List.copyOf(recentItems);
            topItems = List.copyOf(topItems);
        }
    }

    public record Totals(
            long totalViews,
            long totalLikes,
            long totalComments,
            long totalFavorites,
            long totalWorks
    ) { }

    /**
     * @param coverUrl       作品有效封面地址（优先取显式封面，缺省时按品类回退至首集海报、首曲封面或首张图集图片；无可用封面时为 null）
     * @param version        作品当前的版本号：列表里直接删除作品时带上它
     * @param revisionStatus 已发布作品的修订稿状态（DRAFT / IN_REVIEW / REJECTED），没有修订稿时为 null
     */
    public record Item(
            String id,
            String type,
            String status,
            String title,
            String summary,
            String coverUrl,
            Instant updatedAt,
            Instant createdAt,
            long views,
            long likes,
            long comments,
            long favorites,
            long version,
            String revisionStatus
    ) { }
}
