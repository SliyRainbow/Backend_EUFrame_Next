package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.query.MediaAssetAccessService;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 正文插图（BODY_IMAGE）的登记链路与审核修订：作者保存 → article_asset → 触发器 → article_media → 读者鉴权。
 */
class ArticleBodyImageIntegrationTest {

    private static final long AUTHOR_ID = 9_870_001L;
    private static final long REVIEWER_ID = 9_870_002L;
    private static final long ARTICLE_ID = 9_870_101L;
    private static final long EPISODE_ID = 9_870_201L;
    private static final long VIDEO_ASSET_ID = 9_870_301L;
    private static final long FIRST_IMAGE_ID = 9_870_302L;
    private static final long SECOND_IMAGE_ID = 9_870_303L;

    private JdbcTemplate jdbc;
    private JdbcUpdateContentArticleAdapter updates;
    private JdbcContentAdministrationAdapter administration;
    private MediaAssetAccessReader access;

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        updates = new JdbcUpdateContentArticleAdapter(namedJdbc);
        administration = new JdbcContentAdministrationAdapter(namedJdbc);
        access = new MediaAssetAccessService(new JdbcMediaAssetVisibilityReader(namedJdbc),
                new JsoupContentBodyPolicy(),
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty()), new JdbcContentDownloadReader(namedJdbc),
                ContentPolicyTestFixture.allowingReads());
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void authorSavesRegisterBodyImagesSoReadersMayLoadThemAndDropThemWhenRemoved() {
        updates.update(ARTICLE_ID, AUTHOR_ID, 0, model(List.of(SECOND_IMAGE_ID, FIRST_IMAGE_ID)));

        assertEquals(List.of(SECOND_IMAGE_ID, FIRST_IMAGE_ID), bodyImageAssets());
        assertEquals(List.of("BODY_IMAGE", "BODY_IMAGE"), jdbc.queryForList("""
                SELECT role FROM content.article_media
                WHERE article_id = ? AND asset_id IN (?, ?) ORDER BY position
                """, String.class, ARTICLE_ID, FIRST_IMAGE_ID, SECOND_IMAGE_ID));
        assertTrue(access.isReadableAt(FIRST_IMAGE_ID, ContentRating.GENERAL));

        updates.update(ARTICLE_ID, AUTHOR_ID, 1, model(List.of(SECOND_IMAGE_ID)));

        assertEquals(List.of(SECOND_IMAGE_ID), bodyImageAssets());
        assertFalse(access.isReadableAt(FIRST_IMAGE_ID, ContentRating.GENERAL));
    }

    @Test
    void reviewRevisionIsAuditedAndBodyImagesStayOutOfAttachmentAndReplacementEdits() {
        administration.replaceBodyImages(ARTICLE_ID, List.of(FIRST_IMAGE_ID));

        // 审核附件整组重建不碰正文插图
        administration.replaceReviewAttachments(ARTICLE_ID, List.of());
        assertEquals(List.of(FIRST_IMAGE_ID), bodyImageAssets());

        // 只作为正文插图被引用的资产不能拿来做媒体替换
        assertFalse(administration.isCompatibleReviewReplacement(ARTICLE_ID, FIRST_IMAGE_ID, SECOND_IMAGE_ID, REVIEWER_ID));

        // 同一张图兼作封面时，替换只改封面，正文插图的登记保持原样
        jdbc.update("UPDATE content.article SET cover_asset_id = ? WHERE id = ?", FIRST_IMAGE_ID, ARTICLE_ID);
        assertTrue(administration.isCompatibleReviewReplacement(ARTICLE_ID, FIRST_IMAGE_ID, SECOND_IMAGE_ID, REVIEWER_ID));
        administration.replaceReviewAsset(ARTICLE_ID, FIRST_IMAGE_ID, SECOND_IMAGE_ID);
        assertEquals(SECOND_IMAGE_ID, jdbc.queryForObject(
                "SELECT cover_asset_id FROM content.article WHERE id = ?", Long.class, ARTICLE_ID));
        assertEquals(List.of(FIRST_IMAGE_ID), bodyImageAssets());

        ContentAdministrationView.MediaItem bodyImage = administration.findReviewRecord(ARTICLE_ID).orElseThrow()
                .media().stream().filter(item -> "BODY_IMAGE".equals(item.role())).findFirst().orElseThrow();
        assertFalse(bodyImage.editable());

        administration.appendReviewEvent(ARTICLE_ID, REVIEWER_ID, "REVISE", ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, "MODERATOR_REVISION", null, "修正错别字", false);
        assertEquals("REVISE", jdbc.queryForObject(
                "SELECT action FROM content.article_review_event WHERE article_id = ?", String.class, ARTICLE_ID));
    }

    private ContentArticleWriteModel model(List<Long> bodyImages) {
        String body = bodyImages.stream()
                .map(id -> "<p><img src=\"/api/content/media-assets/" + id + "/content\" alt=\"\"></p>")
                .reduce("<p>正文</p>", String::concat);
        return new ContentArticleWriteModel(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, null,
                "带插图的作品", null, body, bodyImages, null, ContentRating.GENERAL,
                Instant.parse("2026-09-26T00:00:00Z"), List.of(), List.of(),
                new ContentArticleWriteModel.VideoWriteModel(List.of(new ContentArticleWriteModel.VideoEpisodeWriteModel(
                        EPISODE_ID, "第一集", 0, VIDEO_ASSET_ID, null, 1_000L, List.of()
                )))
        );
    }

    private List<Long> bodyImageAssets() {
        return jdbc.queryForList("""
                SELECT asset_id FROM content.article_asset
                WHERE article_id = ? AND asset_role = 'BODY_IMAGE' ORDER BY position
                """, Long.class, ARTICLE_ID);
    }

    private void seed() {
        jdbc.batchUpdate("""
                INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', ?, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, List.of(
                new Object[]{AUTHOR_ID, "body-image-author-" + AUTHOR_ID, "USER"},
                new Object[]{REVIEWER_ID, "body-image-reviewer-" + REVIEWER_ID, "EDITOR"}
        ));
        jdbc.batchUpdate("""
                INSERT INTO content.media_asset
                    (id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                     media_kind, mime_type, byte_size, sha256, status)
                VALUES (?, ?, 's3', 'content', ?, ?, ?, ?, 100, ?, 'READY')
                """, List.of(
                new Object[]{VIDEO_ASSET_ID, AUTHOR_ID, "body-image/video.mp4", "video.mp4", "VIDEO", "video/mp4", "d".repeat(64)},
                new Object[]{FIRST_IMAGE_ID, AUTHOR_ID, "body-image/first.png", "first.png", "IMAGE", "image/png", "e".repeat(64)},
                new Object[]{SECOND_IMAGE_ID, AUTHOR_ID, "body-image/second.png", "second.png", "IMAGE", "image/png", "f".repeat(64)}
        ));
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'PUBLIC', '带插图的作品', '<p>正文</p>', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, AUTHOR_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.video_episode (id, article_id, title, position, video_asset_id)
                VALUES (?, ?, '第一集', 0, ?)
                """, EPISODE_ID, ARTICLE_ID, VIDEO_ASSET_ID);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?, ?)", VIDEO_ASSET_ID, FIRST_IMAGE_ID, SECOND_IMAGE_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, REVIEWER_ID);
    }
}
