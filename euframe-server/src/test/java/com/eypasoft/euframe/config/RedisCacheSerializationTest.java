package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.api.query.ContentCreatorView;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.discovery.search.dto.TrendingTermView;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.domain.LevelThreshold;
import org.junit.jupiter.api.Test;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Redis 缓存序列化往返契约测试。
 *
 * <p>由于运行时缓存异常处理器会将反序列化失败降级为告警并回源查询，序列化兼容性退化不会在常规功能测试中显式抛错，
 * 因此所有写入 Redis 缓存的视图与集合类型均须在此验证完整的序列化与反序列化往返一致性。</p>
 */
class RedisCacheSerializationTest {

    private final RedisCacheConfig config = new RedisCacheConfig();

    @SuppressWarnings("unchecked")
    private final RedisSerializer<Object> values = (RedisSerializer<Object>) config
            .redisTemplate(mock(RedisConnectionFactory.class)).getValueSerializer();

    record NullableNumericsAndOptionalRecord(
            String id,
            Long nullableLong,
            Short nullableShort,
            Byte nullableByte,
            Float nullableFloat,
            Integer nullableInt,
            Double nullableDouble,
            BigDecimal amount,
            Instant recordedAt,
            Optional<String> note,
            Optional<ContentCreatorView> featuredCreator
    ) { }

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
        var page = new ContentFeedView.Page(List.of(
                new ContentFeedView.Item(
                        "42", "7", ArticleType.VIDEO, "深夜放送", "简介",
                        new ContentFeedView.CoverView("9", "https://cdn.example/c.png", 1280, 720),
                        new ContentFeedView.AuthorView("7", "柚子茶", null),
                        new ContentFeedView.StatisticsView(23_140L, 186L, 3L, 2L),
                        Instant.parse("2026-09-24T09:40:00Z"),
                        List.of("日常"),
                        new ContentFeedView.VideoPreview("VIDEO", 754_000L)),
                new ContentFeedView.Item(
                        "43", "8", ArticleType.GAME, "星渊边境", "探索作品简介",
                        new ContentFeedView.CoverView("10", "https://cdn.example/g.png", 1280, 640),
                        new ContentFeedView.AuthorView("8", "星河工坊", "https://cdn.example/a.png"),
                        new ContentFeedView.StatisticsView(5_120L, 412L, 18L, 96L),
                        Instant.parse("2026-10-02T12:00:00Z"),
                        List.of("独立游戏", "像素"),
                        new ContentFeedView.GamePreview(
                                "GAME",
                                "Godot",
                                List.of("WINDOWS", "WEB"),
                                List.of("https://cdn.example/s1.png", "https://cdn.example/s2.png")
                        ))),
                "cursor", true, 20);

        assertThat(roundTrip(page)).isEqualTo(page);
    }

    @Test
    void recommendationPagesSurviveTheRoundTrip() {
        var item = new ContentFeedView.Item(
                "42", "7", ArticleType.VIDEO, "深夜放送", "简介",
                new ContentFeedView.CoverView("9", "https://cdn.example/c.png", 1280, 720),
                new ContentFeedView.AuthorView("7", "柚子茶", null),
                new ContentFeedView.StatisticsView(23_140L, 186L, 3L, 2L),
                Instant.parse("2026-09-24T09:40:00Z"),
                List.of("日常"),
                new ContentFeedView.VideoPreview("VIDEO", 754_000L));
        var withSeed = new RecommendationPage(
                List.of(item), "next", true, 20, 123_456_789L, false,
                List.of(new RecommendationPage.Reason(42L, RecallChannel.SIMILAR, "前作")), "batch-1");
        var withoutSeed = new RecommendationPage(List.of(), null, false, 20, null, false, List.of());

        assertThat(roundTrip(withSeed)).isEqualTo(withSeed);
        assertThat(roundTrip(withoutSeed)).isEqualTo(withoutSeed);
    }

    @Test
    void articleDetailsSurviveTheRoundTrip() {
        var source = new ContentArticleDetailView.MediaSourceView(
                "3", "https://cdn.example/v.m3u8", "application/x-mpegURL", 1_048_576L, 754_000L, 1920, 1080);
        var detail = new ContentArticleDetailView(
                "42", "7", ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                "深夜放送", "简介", "<p>正文</p>", ContentRating.GENERAL,
                Instant.parse("2026-09-24T09:40:00Z"), Instant.parse("2026-09-24T10:00:00Z"), 3L,
                List.of("日常"),
                List.of(new ContentArticleDetailView.TaxonomyView("11", "vlog", "日常", "Vlog")),
                source,
                new ContentArticleDetailView.AuthorView("7", "柚子茶", null),
                new ContentArticleDetailView.StatisticsView(23_140L, 186L, 3L, 2L),
                new ContentArticleDetailView.VideoContentView("VIDEO", List.of(new ContentArticleDetailView.VideoEpisodeView(
                        "1", "第一集", 1, source, null, List.of()))));

        assertThat(roundTrip(detail)).isEqualTo(detail);
    }

    @Test
    void siteConfigurationsSurviveTheRoundTrip() {
        var configMap = new LinkedHashMap<String, Object>();
        configMap.put("enabled", true);
        configMap.put("maxUploadBytes", 5_368_709_120L);
        configMap.put("smallLong", 42L);
        configMap.put("smallShort", (short) 7);
        configMap.put("smallByte", (byte) 3);
        configMap.put("floatWeight", 1.25f);
        configMap.put("ratio", 0.5);
        configMap.put("updatedAt", Instant.parse("2026-10-02T12:00:00Z"));
        configMap.put("releaseDate", LocalDate.of(2026, 10, 2));
        configMap.put("channels", new ArrayList<>(List.of("alipay", "wxpay")));

        assertThat(roundTrip(configMap)).isEqualTo(configMap);
        // 配置不存在时缓存的是空表
        assertThat(roundTrip(Collections.emptyMap())).isEqualTo(Map.of());
    }

    @Test
    void optionalInstantCollectionsAndNullableNumericFieldsSurviveTheRoundTrip() {
        var creator = new ContentCreatorView(7L, 12, 23_140L, 186L);
        var populated = new NullableNumericsAndOptionalRecord(
                "rec-1", 42L, (short) 7, (byte) 3, 1.5f, 99, 2.5,
                new BigDecimal("19.95"), Instant.parse("2026-09-24T09:40:00Z"),
                Optional.of("memo"), Optional.of(creator));
        var allNulls = new NullableNumericsAndOptionalRecord(
                "rec-2", null, null, null, null, null, null,
                null, null, Optional.empty(), Optional.empty());

        assertThat(roundTrip(populated)).isEqualTo(populated);
        assertThat(roundTrip(allNulls)).isEqualTo(allNulls);
        // Jdk8Module 将顶层 Optional 解包为其内部值或 null（与 Spring Cache 行为一致）
        assertThat(roundTrip(Optional.of(populated))).isEqualTo(populated);
        assertThat(roundTrip(Optional.empty())).isNull();
        assertThat(roundTrip(Instant.parse("2026-09-24T09:40:00Z")))
                .isEqualTo(Instant.parse("2026-09-24T09:40:00Z"));
        assertThat(roundTrip(List.of(1L, 2L, 3L))).isEqualTo(List.of(1L, 2L, 3L));
        assertThat(roundTrip(Set.of("a", "b"))).isEqualTo(Set.of("a", "b"));
        assertThat(roundTrip(Map.of("k", "v"))).isEqualTo(Map.of("k", "v"));
    }

    @Test
    void polymorphicTypeValidatorRejectsDisallowedTypes() {
        byte[] payload = "[\"java.lang.ProcessBuilder\",{\"command\":[\"echo\",\"pwn\"]}]"
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> values.deserialize(payload))
                .isInstanceOf(SerializationException.class);
    }

    @Test
    void tagStatisticsSurviveTheRoundTrip() {
        var empty = new TagStatistics(0, Map.of());
        var single = new TagStatistics(12, Map.of(7L, 3));
        var multiple = new TagStatistics(1_000, Map.of(1L, 80, 2L, 40, 3L, 450, 5_000_000_000L, 12));

        assertThat(roundTrip(empty)).isEqualTo(empty);
        assertThat(roundTrip(single)).isEqualTo(single);
        assertThat(roundTrip(multiple)).isEqualTo(multiple);
    }

    @Test
    void trendingTermsSurviveTheRoundTrip() {
        var terms = List.of(
                new TrendingTermView("动画", 101L, 12L, 8.75),
                new TrendingTermView("音乐", 202L, 7L, 5.25)
        );
        assertThat(roundTrip(terms)).isEqualTo(terms);
        assertThat(roundTrip(List.of())).isEqualTo(List.of());
    }

    @Test
    void growthRulesSurviveTheRoundTrip() {
        var levels = List.of(
                new GrowthRuleDTO.Level(1L, 1, 0, "萌新", null, null),
                new GrowthRuleDTO.Level(5_000_000_002L, 2, 100, "常客", "https://cdn.example/lv2.png", "{\"badge\":true}")
        );
        var thresholds = List.of(
                new LevelThreshold(2, 100L),
                new LevelThreshold(1, 0L)
        );
        var task = new GrowthRuleDTO.Task(
                10L, "DAILY_COMMENT", "发表评论", "评论任意作品", 10, 5, 3, "DAILY", true);
        var tasks = List.of(
                task,
                new GrowthRuleDTO.Task(11L, "FIRST_POST", "首次投稿", null, 50, 20, 1, "ONCE", false)
        );
        var signIns = List.of(
                new GrowthRuleDTO.SignIn(20L, 1, 5, 5, null, false),
                new GrowthRuleDTO.SignIn(21L, 7, 30, 20, "{\"bonus\":\"frame\"}", true)
        );

        assertThat(roundTrip(levels)).isEqualTo(levels);
        assertThat(roundTrip(thresholds)).isEqualTo(thresholds);
        assertThat(roundTrip(tasks)).isEqualTo(tasks);
        assertThat(roundTrip(task)).isEqualTo(task);
        assertThat(roundTrip(signIns)).isEqualTo(signIns);
        assertThat(roundTrip(List.of())).isEqualTo(List.of());
    }

    @Test
    void contentTaxonomyCatalogSurvivesTheRoundTrip() {
        var empty = new ContentTaxonomyView.Catalog(List.of());
        var populated = new ContentTaxonomyView.Catalog(List.of(
                new ContentTaxonomyView.Term(
                        11L, ArticleType.VIDEO, "anime", "动画", "Anime",
                        "动画与二次元视频", "i-lucide-film", null, true, 10),
                new ContentTaxonomyView.Term(
                        5_000_000_012L, ArticleType.VIDEO, "mad", "MAD·AMV", "MAD/AMV",
                        null, null, 11L, false, 20)
        ));

        assertThat(roundTrip(empty)).isEqualTo(empty);
        assertThat(roundTrip(populated)).isEqualTo(populated);
    }

    @Test
    void cachePrefixUsesVersionTwoNamespace() {
        var manager = config.cacheManager(mock(RedisConnectionFactory.class));
        manager.afterPropertiesSet();
        var cache = manager.getCache("content-article");
        assertThat(cache).isInstanceOf(TransactionAwareCacheDecorator.class);
        var redisCache = (RedisCache) ((TransactionAwareCacheDecorator) cache).getTargetCache();

        assertThat(redisCache.getCacheConfiguration().getKeyPrefixFor("content-article"))
                .isEqualTo("euframe:cache:v2:content-article:");
        assertThat(manager.getCache("content-tag-statistics")).isNotNull();
        assertThat(manager.getCache("content-taxonomy")).isNotNull();
        assertThat(manager.getCache("search-trending")).isNotNull();
        assertThat(manager.getCache("growth-rules")).isNotNull();
        assertThat(manager.getCache("commerce-product-category")).isNotNull();
    }

    private Object roundTrip(Object value) {
        return values.deserialize(values.serialize(value));
    }
}
