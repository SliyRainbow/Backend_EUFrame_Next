package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ChannelHeroPickService;
import com.eypasoft.euframe.content.api.ManageChannelHeroPicksUseCase.WritePick;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader.FeedRequest;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader.FeedSort;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcChannelHeroPickIntegrationTest {
    private static final long AUTHOR = 9_836_101L;
    private static final long EDITOR = 9_836_102L;
    private static final long GAME_A = 9_836_111L;
    private static final long GAME_B = 9_836_112L;
    private static final long GAME_ADULT = 9_836_113L;
    private static final long GAME_TRENDING_1 = 9_836_114L;
    private static final long GAME_TRENDING_2 = 9_836_115L;
    private static final long VIDEO_OTHER = 9_836_116L;

    private JdbcTemplate jdbc;
    private ChannelHeroPickService service;
    private JdbcContentFeedReader feed;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        service = new ChannelHeroPickService(new JdbcChannelHeroPickAdapter(named));
        feed = new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        cleanup();

        for (long id : List.of(AUTHOR, EDITOR)) {
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, status, role, created_at, updated_at)
                    VALUES (?, ?, 'integration-test', 1, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """, id, "hero-pick-user-" + id, id == EDITOR ? "EDITOR" : "USER");
        }
        insertArticle(GAME_A, "GAME", "GENERAL", "Game Alpha", "Alpha author summary", 10L);
        insertArticle(GAME_B, "GAME", "GENERAL", "Game Beta", "Beta author summary", 5L);
        insertArticle(GAME_ADULT, "GAME", "ADULT", "Game Mature Pick", "Adult summary", 80L);
        insertArticle(GAME_TRENDING_1, "GAME", "GENERAL", "Game Trending Top", "Top summary", 5_000L);
        insertArticle(GAME_TRENDING_2, "GAME", "GENERAL", "Game Trending Second", "Second summary", 1_200L);
        insertArticle(VIDEO_OTHER, "VIDEO", "GENERAL", "Video Work", "Video summary", 100L);
        new JdbcArticleTrendingScoreAdapter(named).refreshAll(FeedTestClock.INSTANCE.today());
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) {
            return;
        }
        jdbc.update("DELETE FROM content.hero_pick WHERE article_type IN ('GAME', 'VIDEO')");
        jdbc.update("UPDATE content.hero_pick_channel SET version = 0, updated_by = NULL WHERE article_type IN ('GAME', 'VIDEO')");
        jdbc.update(
                "DELETE FROM content.article WHERE id IN (?, ?, ?, ?, ?, ?)",
                GAME_A, GAME_B, GAME_ADULT, GAME_TRENDING_1, GAME_TRENDING_2, VIDEO_OTHER
        );
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR, EDITOR);
    }

    @Test
    void curatesOrderedPicksPreservesArticleVersionAndServesCuratedHeroWithTrendingBackfill() {
        long versionBefore = jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, GAME_B);
        Instant updatedAtBefore = jdbc.queryForObject(
                "SELECT updated_at FROM content.article WHERE id = ?", Instant.class, GAME_B
        );

        var initial = service.getChannelPicks(ArticleType.GAME);
        assertThat(initial.items()).isEmpty();
        assertThat(initial.heroSlotCount()).isEqualTo(6);

        var saved = service.replaceChannelPicks(
                ArticleType.GAME,
                List.of(
                        new WritePick(GAME_B, "编辑首推：小而精的叙事解谜"),
                        new WritePick(GAME_ADULT, "编辑精选：深沉的成人向分支"),
                        new WritePick(GAME_A, "编辑次推：温暖治愈的旅途")
                ),
                initial.version(),
                EDITOR
        );
        assertThat(saved.version()).isEqualTo(initial.version() + 1);
        assertThat(saved.items()).extracting("articleId")
                .containsExactly(Long.toString(GAME_B), Long.toString(GAME_ADULT), Long.toString(GAME_A));

        assertThat(jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, GAME_B))
                .isEqualTo(versionBefore);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM content.article WHERE id = ?", Instant.class, GAME_B))
                .isEqualTo(updatedAtBefore);
        assertThat(jdbc.queryForObject("SELECT summary FROM content.article WHERE id = ?", String.class, GAME_B))
                .isEqualTo("Beta author summary");

        var generalHero = feed.read(new FeedRequest(
                ArticleType.GAME, FeedSort.CURATED, null, 4, ContentRating.GENERAL,
                List.of(), List.of(), null, FeedTestClock.INSTANCE.today()
        ));
        assertThat(generalHero).extracting(ContentFeedReader.FeedRow::id)
                .containsExactly(GAME_B, GAME_A, GAME_TRENDING_1, GAME_TRENDING_2);
        assertThat(generalHero.getFirst().editorRecommendation()).isEqualTo("编辑首推：小而精的叙事解谜");
        assertThat(generalHero.get(1).editorRecommendation()).isEqualTo("编辑次推：温暖治愈的旅途");

        var adultHero = feed.read(new FeedRequest(
                ArticleType.GAME, FeedSort.CURATED, null, 4, ContentRating.ADULT,
                List.of(), List.of(), null, FeedTestClock.INSTANCE.today()
        ));
        assertThat(adultHero).extracting(ContentFeedReader.FeedRow::id)
                .containsExactly(GAME_B, GAME_ADULT, GAME_A, GAME_TRENDING_1);

        var afterRemoval = service.replaceChannelPicks(
                ArticleType.GAME,
                List.of(new WritePick(GAME_A, "晋升首位的编辑推荐")),
                saved.version(),
                EDITOR
        );
        assertThat(afterRemoval.items()).hasSize(1);
        assertThat(jdbc.queryForObject(
                "SELECT editor_recommendation FROM content.article WHERE id = ?", String.class, GAME_B
        )).isNull();
    }

    @Test
    void rejectsCrossChannelPicksAndFlagsWorksThatLaterBecomePrivate() {
        var initial = service.getChannelPicks(ArticleType.GAME);
        assertThatThrownBy(() -> service.replaceChannelPicks(
                ArticleType.GAME, List.of(new WritePick(VIDEO_OTHER, "跨区错误")), initial.version(), EDITOR
        )).isInstanceOf(BusinessException.class).hasMessageContaining("不属于当前内容分区");

        var saved = service.replaceChannelPicks(
                ArticleType.GAME, List.of(new WritePick(GAME_A, "公开推荐")), initial.version(), EDITOR
        );
        assertThat(saved.items().getFirst().available()).isTrue();

        jdbc.update("UPDATE content.article SET visibility = 'PRIVATE' WHERE id = ?", GAME_A);
        var reloaded = service.getChannelPicks(ArticleType.GAME);
        assertThat(reloaded.items().getFirst().available()).isFalse();

        var publicHero = feed.read(new FeedRequest(
                ArticleType.GAME, FeedSort.CURATED, null, 2, ContentRating.GENERAL,
                List.of(), List.of(), null, FeedTestClock.INSTANCE.today()
        ));
        assertThat(publicHero).extracting(ContentFeedReader.FeedRow::id)
                .doesNotContain(GAME_A)
                .containsExactly(GAME_TRENDING_1, GAME_TRENDING_2);
    }

    private void insertArticle(
            long id, String type, String rating, String title, String summary, long likes
    ) {
        jdbc.update("""
                INSERT INTO content.article(
                    id, author_id, article_type, status, visibility, content_rating,
                    title, summary, body_html, published_at, created_at, updated_at
                ) VALUES (
                    ?, ?, ?, 'PUBLISHED', 'PUBLIC', ?, ?, ?, '<p>Body</p>',
                    '2026-11-15T00:00:00Z'::timestamptz,
                    '2026-11-15T00:00:00Z'::timestamptz,
                    '2026-11-15T00:00:00Z'::timestamptz
                )
                """, id, AUTHOR, type, rating, title, summary);
        if ("GAME".equals(type)) {
            jdbc.update("INSERT INTO content.game_article(article_id, engine) VALUES (?, 'Godot')", id);
        } else if ("VIDEO".equals(type)) {
            jdbc.update("INSERT INTO content.video_article(article_id) VALUES (?)", id);
        }
        jdbc.update("""
                INSERT INTO content.article_stat(article_id, view_count, like_count, comment_count, favorite_count)
                VALUES (?, ?, ?, 0, 0)
                """, id, likes * 10, likes);
    }
}
