package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleType;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 作品检索结构化条件（关键词、分区、排序、发布时间窗口、多标签包含与排除）。
 */
public record ContentSearchCriteria(
        String keyword,
        ArticleType type,
        ContentSearchSort sort,
        ContentSearchPublishedWithin publishedWithin,
        List<String> tags,
        List<String> excludeTags
) {
    public static final int MAX_TAG_COUNT = 10;
    public static final int MAX_TAG_LENGTH = 60;

    public ContentSearchCriteria {
        keyword = keyword == null ? "" : keyword.trim();
        tags = validateNormalizedTags(tags);
        excludeTags = validateNormalizedTags(excludeTags);
        sort = sort == null ? (keyword.isBlank() ? ContentSearchSort.NEWEST : ContentSearchSort.RELEVANCE) : sort;
        publishedWithin = publishedWithin == null ? ContentSearchPublishedWithin.ALL : publishedWithin;
    }

    public static ContentSearchCriteria of(
            String keyword,
            ArticleType type,
            String rawSort,
            String rawPublishedWithin,
            String legacyTag,
            Collection<String> rawTags,
            Collection<String> rawExcludeTags
    ) {
        String trimmedKeyword = keyword == null ? "" : keyword.trim();
        ContentSearchSort parsedSort = ContentSearchSort.parseOrDefault(rawSort, !trimmedKeyword.isBlank());
        ContentSearchPublishedWithin parsedWindow = ContentSearchPublishedWithin.parseOrDefault(rawPublishedWithin);
        List<String> normalizedTags = normalizeTagList(legacyTag, rawTags);
        List<String> normalizedExcludeTags = normalizeTagList(null, rawExcludeTags);
        return new ContentSearchCriteria(
                trimmedKeyword,
                type,
                parsedSort,
                parsedWindow,
                normalizedTags,
                normalizedExcludeTags
        );
    }

    /**
     * 规范化并校验标签集合：支持逗号分隔或重复参数，合并旧单标签参数，限制每组最多 10 个、每个最长 60 字符。
     */
    public static List<String> normalizeTagList(String legacyTag, Collection<String> rawTags) {
        Set<String> normalized = new LinkedHashSet<>();
        if (legacyTag != null && !legacyTag.isBlank()) {
            addValidatedTag(normalized, legacyTag);
        }
        if (rawTags != null) {
            for (String entry : rawTags) {
                if (entry == null || entry.isBlank()) continue;
                for (String piece : entry.split(",")) {
                    if (piece.isBlank()) continue;
                    addValidatedTag(normalized, piece);
                }
            }
        }
        return List.copyOf(normalized);
    }

    private static List<String> validateNormalizedTags(Collection<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) return List.of();
        Set<String> normalized = new LinkedHashSet<>();
        for (String entry : rawTags) {
            if (entry == null || entry.isBlank()) continue;
            addValidatedTag(normalized, entry);
        }
        return List.copyOf(normalized);
    }

    private static void addValidatedTag(Set<String> target, String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return;
        if (trimmed.length() > MAX_TAG_LENGTH) {
            throw new BusinessException(400, "标签名称无效");
        }
        target.add(trimmed.toLowerCase(Locale.ROOT));
        if (target.size() > MAX_TAG_COUNT) {
            throw new BusinessException(400, "单次筛选标签数量不能超过 " + MAX_TAG_COUNT + " 个");
        }
    }

    public boolean hasKeyword() {
        return !keyword.isBlank();
    }

    public boolean isEmpty() {
        return keyword.isBlank() && tags.isEmpty();
    }

    public Instant publishedAfter(Instant now) {
        return publishedWithin.cutoff(now);
    }
}
