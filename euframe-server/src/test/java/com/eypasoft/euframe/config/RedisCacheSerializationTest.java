package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.application.query.ContentCreatorView;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 缓存值必须能按生产的序列化配置原样读回。
 *
 * <p>读不回来不会报错：缓存错误处理器只记一条告警然后回源，缓存就这样悄悄失效了，
 * 功能测试全绿、数据库却每次都在扛。所以每种缓存值都在这里往返一次。</p>
 */
class RedisCacheSerializationTest {

    @SuppressWarnings("unchecked")
    private final RedisSerializer<Object> values = (RedisSerializer<Object>) new RedisCacheConfig()
            .redisTemplate(mock(RedisConnectionFactory.class)).getValueSerializer();

    @Test
    void creatorRankingsSurviveTheRoundTrip() {
        List<ContentCreatorView> ranking = new ArrayList<>(List.of(
                new ContentCreatorView(7L, 12, 23_140L, 186L),
                new ContentCreatorView(8L, 1, 0L, 0L)));

        assertThat(roundTrip(ranking)).isEqualTo(ranking);
    }

    @Test
    void relatedContentCandidatesSurviveTheRoundTrip() {
        List<Long> ranked = new ArrayList<>(List.of(963L, 12L, 5_000_000_000L));

        assertThat(roundTrip(ranked)).isEqualTo(ranked);
        assertThat(roundTrip(new ArrayList<Long>())).isEqualTo(List.of());
    }

    @Test
    void feedPagesSurviveTheRoundTrip() {
        var page = new ContentFeedView.Page(List.of(new ContentFeedView.Item(
                "42", "7", ArticleType.VIDEO, "深夜放送", "简介",
                new ContentFeedView.CoverView("9", "https://cdn.example/c.png", 1280, 720),
                new ContentFeedView.AuthorView("7", "柚子茶", null),
                new ContentFeedView.StatisticsView(23_140L, 186L, 3L, 2L),
                Instant.parse("2026-09-24T09:40:00Z"),
                List.of("日常"),
                new ContentFeedView.VideoPreview("VIDEO", 754_000L))), "cursor", true, 20);

        assertThat(roundTrip(page)).isEqualTo(page);
    }

    @Test
    void articleDetailsSurviveTheRoundTrip() {
        var source = new ContentArticleDetailView.MediaSourceView(
                "3", "https://cdn.example/v.m3u8", "application/x-mpegURL", 1_048_576L, 754_000L, 1920, 1080);
        var detail = new ContentArticleDetailView(
                "42", "7", ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                "late-night", "深夜放送", "简介", "<p>正文</p>", ContentRating.GENERAL,
                Instant.parse("2026-09-24T09:40:00Z"), Instant.parse("2026-09-24T10:00:00Z"), 3L,
                List.of("日常"),
                List.of(new ContentArticleDetailView.TaxonomyView("genre", "类型", "Genre", "11", "vlog", "日常", "Vlog")),
                source,
                new ContentArticleDetailView.AuthorView("7", "柚子茶", null),
                new ContentArticleDetailView.StatisticsView(23_140L, 186L, 3L, 2L),
                new ContentArticleDetailView.VideoContentView("VIDEO", List.of(new ContentArticleDetailView.VideoEpisodeView(
                        "1", "第一集", 1, true, source, null, List.of()))));

        assertThat(roundTrip(detail)).isEqualTo(detail);
    }

    @Test
    void siteConfigurationsSurviveTheRoundTrip() {
        var config = new java.util.LinkedHashMap<String, Object>();
        config.put("enabled", true);
        config.put("maxUploadBytes", 5_368_709_120L);
        config.put("ratio", 0.5);
        config.put("channels", new ArrayList<>(List.of("alipay", "wxpay")));

        assertThat(roundTrip(config)).isEqualTo(config);
        // 配置不存在时缓存的是空表
        assertThat(roundTrip(java.util.Collections.emptyMap())).isEqualTo(java.util.Map.of());
    }

    private Object roundTrip(Object value) {
        return values.deserialize(values.serialize(value));
    }
}
