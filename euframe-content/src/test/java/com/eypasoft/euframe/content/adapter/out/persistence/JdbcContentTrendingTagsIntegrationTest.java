package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.application.query.ContentSearchQueryService;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JdbcContentTrendingTagsIntegrationTest {
    private static final long AUTHOR_ID = 9_620_001L;
    private static final long BANNED_AUTHOR_ID = 9_620_002L;

    private static final long ARTICLE_GENERAL_HOT = 9_620_101L;
    private static final long ARTICLE_GENERAL_FALLBACK = 9_620_102L;
    private static final long ARTICLE_TEEN = 9_620_103L;
    private static final long ARTICLE_ADULT = 9_620_104L;
    private static final long ARTICLE_UNLISTED = 9_620_105L;
    private static final long ARTICLE_BANNED = 9_620_106L;
    private static final long ARTICLE_TIE_A = 9_620_107L;
    private static final long ARTICLE_TIE_B = 9_620_108L;

    private static final long TAG_GENERAL_HOT = 9_620_201L;
    private static final long TAG_GENERAL_FALLBACK = 9_620_202L;
    private static final long TAG_TEEN_ONLY = 9_620_203L;
    private static final long TAG_ADULT_ONLY = 9_620_204L;
    private static final long TAG_HIDDEN = 9_620_205L;
    private static final long TAG_TIE_LOW_ID = 9_620_206L;
    private static final long TAG_TIE_HIGH_ID = 9_620_207L;

    private JdbcTemplate jdbc;
    private JdbcContentSearchReader search;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        search = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(dataSource),
                ContentPolicyTestFixture.allowingReads()
        );
        cleanup();

        user(AUTHOR_ID, 1);
        user(BANNED_AUTHOR_ID, 0);

        tag(TAG_GENERAL_HOT, "TrendingHotTag", "trendinghottag");
        tag(TAG_GENERAL_FALLBACK, "FallbackPublicTag", "fallbackpublictag");
        tag(TAG_TEEN_ONLY, "TeenOnlyTag", "teenonlytag");
        tag(TAG_ADULT_ONLY, "AdultOnlyTag", "adultonlytag");
        tag(TAG_HIDDEN, "HiddenOnlyTag", "hiddenonlytag");

        article(ARTICLE_GENERAL_HOT, AUTHOR_ID, "PUBLISHED", "PUBLIC", "GENERAL", 100, 10);
        article(ARTICLE_GENERAL_FALLBACK, AUTHOR_ID, "PUBLISHED", "PUBLIC", "GENERAL", 20, 2);
        article(ARTICLE_TEEN, AUTHOR_ID, "PUBLISHED", "PUBLIC", "TEEN", 50, 5);
        article(ARTICLE_ADULT, AUTHOR_ID, "PUBLISHED", "PUBLIC", "ADULT", 500, 80);
        article(ARTICLE_UNLISTED, AUTHOR_ID, "PUBLISHED", "UNLISTED", "GENERAL", 1000, 100);
        article(ARTICLE_BANNED, BANNED_AUTHOR_ID, "PUBLISHED", "PUBLIC", "GENERAL", 1000, 100);

        // Give ARTICLE_GENERAL_HOT and ARTICLE_ADULT recent trending scores; leave FALLBACK without trending score row.
        trendingScore(ARTICLE_GENERAL_HOT, 12.0, true);
        trendingScore(ARTICLE_ADULT, 25.0, true);

        attachTag(ARTICLE_GENERAL_HOT, TAG_GENERAL_HOT);
        attachTag(ARTICLE_GENERAL_FALLBACK, TAG_GENERAL_FALLBACK);
        attachTag(ARTICLE_TEEN, TAG_TEEN_ONLY);
        attachTag(ARTICLE_ADULT, TAG_ADULT_ONLY);
        attachTag(ARTICLE_UNLISTED, TAG_HIDDEN);
        attachTag(ARTICLE_BANNED, TAG_HIDDEN);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void filtersTrendingTagsStrictlyByViewerContentRatingAndVisibility() {
        List<ContentSearchReader.TrendingTagRow> general = search.trendingTags(10, ContentRating.GENERAL);
        assertThat(general).extracting(ContentSearchReader.TrendingTagRow::name)
                .containsExactly("TrendingHotTag", "FallbackPublicTag")
                .doesNotContain("TeenOnlyTag", "AdultOnlyTag", "HiddenOnlyTag");

        List<ContentSearchReader.TrendingTagRow> teen = search.trendingTags(10, ContentRating.TEEN);
        assertThat(teen).extracting(ContentSearchReader.TrendingTagRow::name)
                .containsExactly("TrendingHotTag", "TeenOnlyTag", "FallbackPublicTag")
                .doesNotContain("AdultOnlyTag", "HiddenOnlyTag");

        List<ContentSearchReader.TrendingTagRow> adult = search.trendingTags(10, ContentRating.ADULT);
        assertThat(adult).extracting(ContentSearchReader.TrendingTagRow::name)
                .containsExactly("AdultOnlyTag", "TrendingHotTag", "TeenOnlyTag", "FallbackPublicTag")
                .doesNotContain("HiddenOnlyTag");

        // Bound limit strictly
        List<ContentSearchReader.TrendingTagRow> limited = search.trendingTags(1, ContentRating.GENERAL);
        assertThat(limited).extracting(ContentSearchReader.TrendingTagRow::name)
                .containsExactly("TrendingHotTag");
    }

    @Test
    void preservesExactTieBreakingByScoreCountAndTagId() {
        tag(TAG_TIE_LOW_ID, "TieLowIdTag", "tielowidtag");
        tag(TAG_TIE_HIGH_ID, "TieHighIdTag", "tiehighidtag");
        article(ARTICLE_TIE_A, AUTHOR_ID, "PUBLISHED", "PUBLIC", "GENERAL", 10, 0);
        article(ARTICLE_TIE_B, AUTHOR_ID, "PUBLISHED", "PUBLIC", "GENERAL", 10, 0);
        trendingScore(ARTICLE_TIE_A, 50.0, true);
        trendingScore(ARTICLE_TIE_B, 50.0, true);
        attachTag(ARTICLE_TIE_A, TAG_TIE_LOW_ID);
        attachTag(ARTICLE_TIE_B, TAG_TIE_HIGH_ID);

        List<ContentSearchReader.TrendingTagRow> rows = search.trendingTags(10, ContentRating.GENERAL);
        assertThat(rows).extracting(ContentSearchReader.TrendingTagRow::name)
                .startsWith("TieLowIdTag", "TieHighIdTag", "TrendingHotTag", "FallbackPublicTag");
    }

    @Test
    void cachesCanonicalTop20InQueryServiceAcrossLimitsAndEnabledTypes() {
        AtomicReference<RuntimeSettingsProvider.FeatureModules> modules =
                new AtomicReference<>(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        RuntimeSettingsProvider settings = new RuntimeSettingsProvider() {
            @Override public boolean allowRegistration() { return true; }
            @Override public boolean requireEmailVerification() { return false; }
            @Override public String siteName() { return "EUFrame"; }
            @Override public String defaultAvatarUrl() { return ""; }
            @Override public boolean allowComments() { return true; }
            @Override public boolean allowDanmaku() { return true; }
            @Override public boolean requireReviewBeforePublish() { return true; }
            @Override public boolean mallEnabled() { return true; }
            @Override public boolean allowPointsPayment() { return true; }
            @Override public boolean requireProductReview() { return true; }
            @Override public java.math.BigDecimal minWithdrawAmount() { return java.math.BigDecimal.TEN; }
            @Override public QqOAuthSettings qqOAuth() { return RuntimeSettingsProvider.DEFAULTS.qqOAuth(); }
            @Override public String siteUrl() { return ""; }
            @Override public EpaySettings epay() { return RuntimeSettingsProvider.DEFAULTS.epay(); }
            @Override public DownloadPolicy downloadPolicy() { return RuntimeSettingsProvider.DEFAULTS.downloadPolicy(); }
            @Override public com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy() {
                return RuntimeSettingsProvider.DEFAULTS.uploadPolicy();
            }
            @Override public FeatureModules featureModules() { return modules.get(); }
        };
        ContentAccessPolicy policy = Mockito.mock(ContentAccessPolicy.class, call -> {
            if ("enabledTypes".equals(call.getMethod().getName())) {
                return Arrays.stream(ArticleType.values())
                        .filter(type -> modules.get().allowsArticleType(type.name()))
                        .map(Enum::name)
                        .toList();
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
        JdbcContentSearchReader realReader = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()),
                policy
        );
        AtomicInteger dbCalls = new AtomicInteger();
        ContentSearchReader countingReader = new ContentSearchReader() {
            @Override
            public List<TrendingTagRow> trendingTags(int limit, ContentRating viewerRating) {
                dbCalls.incrementAndGet();
                assertThat(limit).isEqualTo(20);
                return realReader.trendingTags(limit, viewerRating);
            }
            @Override public List<String> suggestions(String keyword, int size, ContentRating viewerRating) { return List.of(); }
            @Override public java.util.Map<ArticleType, com.eypasoft.euframe.common.model.PageResult<SearchRow>> overview(
                    String keyword, int size, ContentRating viewerRating) { return java.util.Map.of(); }
            @Override public com.eypasoft.euframe.common.model.PageResult<SearchRow> search(
                    String keyword, ArticleType type, com.eypasoft.euframe.common.model.PageWindow pageable,
                    boolean popularFirst, ContentRating viewerRating) { throw new UnsupportedOperationException(); }
            @Override public com.eypasoft.euframe.common.model.PageResult<SearchRow> search(
                    com.eypasoft.euframe.content.api.query.ContentSearchCriteria criteria,
                    com.eypasoft.euframe.common.model.PageWindow pageable, ContentRating viewerRating) {
                throw new UnsupportedOperationException();
            }
            @Override public com.eypasoft.euframe.common.model.PageResult<SearchRow> findByTag(
                    String tag, String keyword, ArticleType type, com.eypasoft.euframe.common.model.PageWindow pageable,
                    ContentRating viewerRating) { throw new UnsupportedOperationException(); }
            @Override public com.eypasoft.euframe.common.model.PageResult<SearchRow> findByAuthor(
                    long authorId, ArticleType type, com.eypasoft.euframe.content.api.query.AuthorWorkSort sort,
                    String keyword, com.eypasoft.euframe.common.model.PageWindow pageable, ContentRating viewerRating) {
                throw new UnsupportedOperationException();
            }
            @Override public com.eypasoft.euframe.common.model.PageResult<SearchRow> findOwned(
                    long ownerId, ArticleType type, com.eypasoft.euframe.common.model.PageWindow pageable) {
                throw new UnsupportedOperationException();
            }
            @Override public com.eypasoft.euframe.common.model.PageResult<SearchRow> findFavorites(
                    long ownerId, Long viewerId, Long collectionId, ArticleType type, String keyword,
                    com.eypasoft.euframe.common.model.PageWindow pageable, ContentRating viewerRating) {
                throw new UnsupportedOperationException();
            }
        };
        ContentSearchQueryService service = new ContentSearchQueryService(
                countingReader,
                mock(MediaAssetReader.class),
                PreviewMediaDelivery.of(asset -> new com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.AccessGrant(
                        "https://cdn.example/" + asset.storageKey(), Instant.EPOCH)),
                Optional.empty(),
                settings
        );

        List<ContentSearchView.TrendingTag> generalTop1 = service.trendingTags(1, ContentRating.GENERAL);
        List<ContentSearchView.TrendingTag> generalTop10 = service.trendingTags(10, ContentRating.GENERAL);
        assertThat(dbCalls.get()).isEqualTo(1);
        assertThat(generalTop1).extracting(ContentSearchView.TrendingTag::name).containsExactly("TrendingHotTag");
        assertThat(generalTop10).extracting(ContentSearchView.TrendingTag::name)
                .containsExactly("TrendingHotTag", "FallbackPublicTag");

        List<ContentSearchView.TrendingTag> adultTop10 = service.trendingTags(10, ContentRating.ADULT);
        assertThat(dbCalls.get()).isEqualTo(2);
        assertThat(adultTop10).extracting(ContentSearchView.TrendingTag::name)
                .containsExactly("AdultOnlyTag", "TrendingHotTag", "TeenOnlyTag", "FallbackPublicTag");

        // Disabling LITERATURE invalidates the cache key so disabled content types never leak.
        modules.set(new RuntimeSettingsProvider.FeatureModules(true, true, true, false, true, true, true, true));
        List<ContentSearchView.TrendingTag> disabledGeneral = service.trendingTags(10, ContentRating.GENERAL);
        assertThat(dbCalls.get()).isEqualTo(3);
        assertThat(disabledGeneral).isEmpty();
    }

    private void user(long id, int status) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', ?,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "trending-tag-user-" + id, status);
    }

    private void tag(long id, String name, String normalized) {
        jdbc.update("""
                INSERT INTO content.tag (id, name, normalized_name)
                VALUES (?, ?, ?)
                """, id, name, normalized);
    }

    private void article(long id, long authorId, String status, String visibility, String rating, long views, long likes) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, content_rating, published_at
                ) VALUES (?, ?, 'LITERATURE', ?, ?, ?, '', ?, CURRENT_TIMESTAMP)
                """, id, authorId, status, visibility, "Trending fixture " + id, rating);
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", id);
        jdbc.update("""
                INSERT INTO content.article_stat (article_id, view_count, like_count)
                VALUES (?, ?, ?)
                """, id, views, likes);
    }

    private void trendingScore(long articleId, double recentScore, boolean hasRecentViews) {
        jdbc.update("""
                INSERT INTO content.article_trending_score (
                    article_id, recent_trending_score, historical_trending_score, has_recent_views, ranking_day
                ) VALUES (?, ?, ?, ?, CURRENT_DATE)
                """, articleId, recentScore, recentScore, hasRecentViews);
    }

    private void attachTag(long articleId, long tagId) {
        jdbc.update("""
                INSERT INTO content.article_tag (article_id, tag_id, position)
                VALUES (?, ?, 0)
                """, articleId, tagId);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?, ?, ?, ?, ?, ?, ?)",
                ARTICLE_GENERAL_HOT, ARTICLE_GENERAL_FALLBACK, ARTICLE_TEEN, ARTICLE_ADULT,
                ARTICLE_UNLISTED, ARTICLE_BANNED, ARTICLE_TIE_A, ARTICLE_TIE_B);
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?, ?, ?, ?, ?, ?)",
                TAG_GENERAL_HOT, TAG_GENERAL_FALLBACK, TAG_TEEN_ONLY, TAG_ADULT_ONLY, TAG_HIDDEN,
                TAG_TIE_LOW_ID, TAG_TIE_HIGH_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, BANNED_AUTHOR_ID);
    }
}
