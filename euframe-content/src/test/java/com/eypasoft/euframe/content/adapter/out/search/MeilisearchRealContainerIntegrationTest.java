package com.eypasoft.euframe.content.adapter.out.search;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchIndexLoader;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchReader;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentTagAdapter;
import com.eypasoft.euframe.content.adapter.out.persistence.TagSynonymMemoryCache;
import com.eypasoft.euframe.content.application.command.ContentTagAdministrationService;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader.SearchRow;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.meilisearch.MeilisearchClient;
import com.eypasoft.euframe.meilisearch.MeilisearchConfig;
import com.eypasoft.euframe.testsupport.MeilisearchIntegrationServer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 基于真实 PostgreSQL 19 + 真实 Meilisearch 1.60 容器的端到端全文检索、脏队列增量下架/软删清理及蓝绿全量重建集成测试。
 */
class MeilisearchRealContainerIntegrationTest {
    private static final long AUTHOR_ID = 9_785_001L;
    private static final long OPERATOR_ID = 9_785_002L;
    private static final long TAG_CANONICAL = 9_785_101L;
    private static final long TAG_ALIAS_CN = 9_785_102L;
    private static final long TAG_ENGINE_UPPER = 9_785_103L;
    private static final long TAG_ENGINE_LOWER = 9_785_104L;

    private static final long VIDEO_EXACT = 9_785_201L;
    private static final long NOVEL_BODY_HIT = 9_785_202L;
    private static final long MUSIC_CREDIT_HIT = 9_785_203L;
    private static final long ADULT_GAME = 9_785_204L;

    private JdbcTemplate jdbc;
    private MeilisearchClient client;
    private String indexPrefix;
    private MeilisearchContentSearchAdapter adapter;
    private ContentTagAdministrationService tagAdmin;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        cleanup();

        insertUser(AUTHOR_ID, "meili-real-author");
        insertUser(OPERATOR_ID, "meili-real-editor");
        insertTag(TAG_CANONICAL, "暮光闪闪");
        insertTag(TAG_ALIAS_CN, "紫悦");
        insertTag(TAG_ENGINE_UPPER, "Ren'Py");
        insertTag(TAG_ENGINE_LOWER, "renpy");

        // 1. 标题直接命中 + 挂规范标签「暮光闪闪」
        insertArticle(VIDEO_EXACT, "VIDEO", "GENERAL", "【熟肉】天琴的人类学与暮光闪闪",
                "经典同人动画短片", "【熟肉】天琴的人类学与暮光闪闪\n经典同人动画短片\n");
        attachTag(VIDEO_EXACT, TAG_CANONICAL, 0);

        // 2. 长篇小说：标题无关，仅在第二章正文中提及「天琴」与「人类学」
        insertArticle(NOVEL_BODY_HIT, "LITERATURE", "GENERAL", "坎特洛特皇家图书馆纪事",
                "日常长篇小说", "坎特洛特皇家图书馆纪事\n日常长篇小说\n");
        jdbc.update("""
                INSERT INTO content.literature_article (article_id, word_count, reading_minutes)
                VALUES (?, 2400, 8)
                """, NOVEL_BODY_HIT);
        jdbc.update("""
                INSERT INTO content.literature_chapter (id, article_id, position, title, body_html, search_text, word_count, published_at)
                VALUES (9785301, ?, 0, '第一章 序幕', '<p>清晨的阳光洒在书架上。</p>', '清晨的阳光洒在书架上。', 12, CURRENT_TIMESTAMP),
                       (9785302, ?, 1, '第二章 偶遇', '<p>她在角落读着天琴撰写的人类学笔记。</p>', '她在角落读着天琴撰写的人类学笔记。', 18, CURRENT_TIMESTAMP)
                """, NOVEL_BODY_HIT, NOVEL_BODY_HIT);

        // 3. 音乐作品：测试曲师署名（PrinceWhateverer）拼写容错召回
        insertArticle(MUSIC_CREDIT_HIT, "MUSIC", "GENERAL", "Frailty 同人摇滚单曲",
                "同人摇滚", "Frailty 同人摇滚单曲\n同人摇滚\n");
        jdbc.update("""
                INSERT INTO content.music_article (article_id, album_title, album_artist)
                VALUES (?, 'Reinvent', 'PrinceWhateverer')
                """, MUSIC_CREDIT_HIT);

        // 4. 成人分级游戏：验证 GENERAL 查看者绝不会越级检出
        insertArticle(ADULT_GAME, "GAME", "ADULT", "天琴的秘密夜巡",
                "限制级游戏", "天琴的秘密夜巡\n限制级游戏\n");
        attachTag(ADULT_GAME, TAG_ENGINE_UPPER, 0);

        indexPrefix = "euframe_it_" + System.nanoTime() + "_";
        client = new MeilisearchClient(new MeilisearchConfig(
                true,
                MeilisearchIntegrationServer.baseUrl(),
                MeilisearchIntegrationServer.MASTER_KEY,
                indexPrefix,
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(15),
                Duration.ofSeconds(5)
        ));

        var synonymCache = new TagSynonymMemoryCache();
        var fallback = new JdbcContentSearchReader(named, ContentPolicyTestFixture.allowingReads(), synonymCache);
        var loader = new JdbcContentSearchIndexLoader(named, synonymCache);
        adapter = new MeilisearchContentSearchAdapter(
                fallback, loader, ContentPolicyTestFixture.allowingReads(), Optional.of(client));
        tagAdmin = new ContentTagAdministrationService(new JdbcContentTagAdapter(named, synonymCache), Optional.of(adapter));

        tagAdmin.alias(TAG_ALIAS_CN, TAG_CANONICAL, OPERATOR_ID);
        tagAdmin.addAliasByName(TAG_CANONICAL, "Twilight Sparkle", OPERATOR_ID);
        tagAdmin.alias(TAG_ENGINE_LOWER, TAG_ENGINE_UPPER, OPERATOR_ID);

        var status = adapter.synchronize(true);
        assertThat(status.activeEngine()).isEqualTo("MEILISEARCH");
        assertThat(status.meilisearchHealthy()).isTrue();
        assertThat(status.indexReady()).isTrue();
        assertThat(status.indexedDocuments()).isGreaterThanOrEqualTo(4L);
        assertThat(status.activeSynonymGroups()).isGreaterThanOrEqualTo(1);
    }

    @AfterEach
    void tearDown() {
        if (client != null && indexPrefix != null) {
            try {
                long task = client.deleteIndex(indexPrefix + "articles");
                if (task >= 0) client.waitForTask(task, Duration.ofSeconds(5));
            } catch (Exception ignored) {
                // 测试清理忽略容器瞬态错误
            }
            client.close();
        }
        cleanup();
    }

    @Test
    void realMeilisearchHandlesCjkTokenizationSynonymsTypoToleranceRatingGatesAndTriggerDrivenSoftDeleteAndTakeDown() {
        assertThat(client.ensureIndex(indexPrefix + "articles", "docId")).isEqualTo(-1L);
        // 1. 中文自然分词 + 标题权重优先于小说章节正文顺带命中
        PageResult<SearchRow> cjkRanked = adapter.search("天琴人类学", null, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(cjkRanked.content()).extracting(SearchRow::id).containsExactly(VIDEO_EXACT, NOVEL_BODY_HIT);

        // 2. 双向同义词词典生效：搜「紫悦」或「Twilight Sparkle」均可召回仅含「暮光闪闪」的视频
        PageResult<SearchRow> byChineseSynonym = adapter.search("紫悦", null, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(byChineseSynonym.content()).extracting(SearchRow::id).contains(VIDEO_EXACT);

        PageResult<SearchRow> byEnglishSynonym = adapter.search("Twilight Sparkle", null, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(byEnglishSynonym.content()).extracting(SearchRow::id).contains(VIDEO_EXACT);

        // 3. 英文曲师拼写容错（Typo Tolerance：少打一个字母 PrinceWhatevrer 仍命中 PrinceWhateverer）
        PageResult<SearchRow> typoHit = adapter.search("PrinceWhatevrer", ArticleType.MUSIC, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(typoHit.content()).extracting(SearchRow::id).containsExactly(MUSIC_CREDIT_HIT);

        // 4. 分级门禁严格过滤：GENERAL 读者看不到 ADULT 游戏且 totalElements 精确为 0
        Map<ArticleType, PageResult<SearchRow>> generalOverview = adapter.overview("天琴", 8, ContentRating.GENERAL);
        assertThat(generalOverview.get(ArticleType.GAME).content()).isEmpty();
        assertThat(generalOverview.get(ArticleType.GAME).totalElements()).isZero();
        Map<ArticleType, PageResult<SearchRow>> adultOverview = adapter.overview("天琴", 8, ContentRating.ADULT);
        assertThat(adultOverview.get(ArticleType.GAME).content()).extracting(SearchRow::id).containsExactly(ADULT_GAME);

        // 5. 模拟真实软删除（按领域规则不修改 updated_at）：验证触发器脏队列驱动增量对账彻底清除外部索引文档且 totalElements 归零
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP, version = version + 1 WHERE id = ?", VIDEO_EXACT);
        adapter.synchronize(false);
        PageResult<SearchRow> afterSoftDelete = adapter.search("紫悦", null, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(afterSoftDelete.content()).isEmpty();
        assertThat(afterSoftDelete.totalElements()).isZero();

        // 6. 模拟审核下架（不修改 updated_at）：同样由脏队列立即从外部索引剔除
        jdbc.update("UPDATE content.article SET status = 'REJECTED', version = version + 1 WHERE id = ?", MUSIC_CREDIT_HIT);
        adapter.synchronize(false);
        PageResult<SearchRow> afterTakeDown = adapter.search("PrinceWhateverer", ArticleType.MUSIC, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(afterTakeDown.content()).isEmpty();
        assertThat(afterTakeDown.totalElements()).isZero();
    }

    private void insertUser(long id, String username) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, nickname, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, ?, 'test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, username, username);
    }

    private void insertTag(long id, String name) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                id, name, name.toLowerCase(Locale.ROOT));
    }

    private void attachTag(long articleId, long tagId, int position) {
        jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, ?)",
                articleId, tagId, position);
    }

    private void insertArticle(long id, String type, String rating, String title, String summary, String searchText) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, content_rating,
                                             title, summary, body_html, search_text, published_at, created_at, updated_at)
                VALUES (?, ?, ?, 'PUBLISHED', 'PUBLIC', ?, ?, ?, '', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, id, AUTHOR_ID, type, rating, title, summary, searchText);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR_ID);
        jdbc.update("""
                DELETE FROM content.tag_alias
                WHERE tag_id IN (?, ?, ?) OR canonical_tag_id IN (?, ?, ?)
                   OR created_by = ?
                """, TAG_CANONICAL, TAG_ALIAS_CN, TAG_ENGINE_LOWER, TAG_CANONICAL, TAG_ENGINE_UPPER, TAG_ALIAS_CN, OPERATOR_ID);
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?, ?, ?) OR lower(name) = 'twilight sparkle'",
                TAG_CANONICAL, TAG_ALIAS_CN, TAG_ENGINE_UPPER, TAG_ENGINE_LOWER);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, OPERATOR_ID);
    }
}
