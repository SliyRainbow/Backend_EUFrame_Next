package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryContent;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 图集投稿的持久化：稳定图片 id 原位更新、换序、增删，以及审核放行的「至少一张可用图片」。 */
class GalleryAuthoringIntegrationTest {

    private static final long AUTHOR_ID = 9_871_001L;
    private static final List<Long> IMAGE_IDS = List.of(9_871_101L, 9_871_102L, 9_871_103L, 9_871_104L);
    private static final String REQUEST_HASH = "e".repeat(64);

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcCreateContentArticleAdapter creates;
    private JdbcUpdateContentArticleAdapter updates;
    private JdbcContentArticleReader reader;
    private JdbcContentAdministrationAdapter administration;
    private UUID requestId;
    private Long articleId;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        creates = new JdbcCreateContentArticleAdapter(namedJdbc);
        updates = new JdbcUpdateContentArticleAdapter(namedJdbc);
        reader = new JdbcContentArticleReader(namedJdbc);
        administration = new JdbcContentAdministrationAdapter(namedJdbc);
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void keepsStableImageIdsWhileReorderingRemovingAndAddingImages() {
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model(GalleryLayout.GRID, List.of(
                image(null, IMAGE_IDS.get(0), 0, "第一张"),
                image(null, IMAGE_IDS.get(1), 1, "第二张"),
                image(null, IMAGE_IDS.get(2), 2, "第三张")
        ))).articleId();
        List<Long> created = imageRowIds();
        assertEquals(3, created.size());
        assertEquals("GRID", jdbc.queryForObject(
                "SELECT layout_style FROM content.gallery_article WHERE article_id = ?", String.class, articleId));

        // 第三张挪到最前、删掉第二张、末尾新增一张
        updates.update(articleId, AUTHOR_ID, 0, model(GalleryLayout.SLIDESHOW, List.of(
                image(created.get(2), IMAGE_IDS.get(2), 0, "现在是第一张"),
                image(created.get(0), IMAGE_IDS.get(0), 1, "第一张"),
                image(null, IMAGE_IDS.get(3), 2, "新加的")
        )));

        GalleryContent gallery = (GalleryContent) reader.findById(articleId).orElseThrow().content();
        assertEquals("SLIDESHOW", gallery.layoutStyle());
        assertEquals(List.of(created.get(2), created.get(0)),
                gallery.images().stream().limit(2).map(GalleryContent.GalleryImage::id).toList());
        assertEquals(List.of("现在是第一张", "第一张", "新加的"),
                gallery.images().stream().map(GalleryContent.GalleryImage::title).toList());
        assertFalse(imageRowIds().contains(created.get(1)));
    }

    @Test
    void clearsAStaleThumbnailWhenTheImageItselfIsReplaced() {
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model(GalleryLayout.MASONRY, List.of(
                image(null, IMAGE_IDS.get(0), 0, null)
        ))).articleId();
        long imageRowId = imageRowIds().getFirst();
        jdbc.update("UPDATE content.gallery_image SET thumbnail_asset_id = ? WHERE id = ?", IMAGE_IDS.get(3), imageRowId);

        updates.update(articleId, AUTHOR_ID, 0, model(GalleryLayout.MASONRY, List.of(
                image(imageRowId, IMAGE_IDS.get(0), 0, "只改标题")
        )));
        assertEquals(IMAGE_IDS.get(3), jdbc.queryForObject(
                "SELECT thumbnail_asset_id FROM content.gallery_image WHERE id = ?", Long.class, imageRowId));

        updates.update(articleId, AUTHOR_ID, 1, model(GalleryLayout.MASONRY, List.of(
                image(imageRowId, IMAGE_IDS.get(1), 0, "换了图")
        )));
        assertNull(jdbc.queryForObject(
                "SELECT thumbnail_asset_id FROM content.gallery_image WHERE id = ?", Long.class, imageRowId));
    }

    @Test
    void rejectsImageIdsThatBelongToAnotherGallery() {
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model(GalleryLayout.MASONRY, List.of(
                image(null, IMAGE_IDS.get(0), 0, null)
        ))).articleId();

        assertThrows(BusinessException.class, () -> updates.update(articleId, AUTHOR_ID, 0,
                model(GalleryLayout.MASONRY, List.of(image(9_871_999L, IMAGE_IDS.get(0), 0, null)))));
    }

    @Test
    void rejectsSpecifiedImageIdsWhenCreatingGallery() {
        requestId = UUID.randomUUID();
        assertThrows(BusinessException.class, () -> creates.create(requestId, AUTHOR_ID, REQUEST_HASH,
                model(GalleryLayout.GRID, List.of(
                        image(null, IMAGE_IDS.get(0), 0, "合法"),
                        image(9_871_999L, IMAGE_IDS.get(1), 1, "非法指定 ID")
                ))));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM content.gallery_image gi JOIN content.article a ON a.id = gi.article_id WHERE a.author_id = ?",
                Long.class, AUTHOR_ID));
    }

    @Test
    void batchesMixedImageWritesAndThrowsConflictWhenARetainedImageDisappearsDuringUpdate() {
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model(GalleryLayout.GRID, List.of(
                image(null, IMAGE_IDS.get(0), 0, "图一"),
                image(null, IMAGE_IDS.get(1), 1, "图二")
        ))).articleId();
        List<Long> created = imageRowIds();
        assertEquals(2, created.size());

        AtomicInteger insertBatches = new AtomicInteger();
        AtomicInteger updateBatches = new AtomicInteger();
        NamedParameterJdbcTemplate countingJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("INSERT INTO content.gallery_image")) insertBatches.incrementAndGet();
                if (sql.contains("UPDATE content.gallery_image")) updateBatches.incrementAndGet();
                return super.batchUpdate(sql, batchArgs);
            }
        };
        new JdbcGalleryContentWriter(countingJdbc).replaceImages(articleId, List.of(
                image(created.get(1), IMAGE_IDS.get(1), 0, "图二更新"),
                image(null, IMAGE_IDS.get(2), 1, "图三新增"),
                image(created.get(0), IMAGE_IDS.get(0), 2, "图一更新"),
                image(null, IMAGE_IDS.get(3), 3, "图四新增")
        ));
        assertEquals(1, updateBatches.get());
        assertEquals(1, insertBatches.get());

        GalleryContent gallery = (GalleryContent) reader.findById(articleId).orElseThrow().content();
        assertEquals(List.of("图二更新", "图三新增", "图一更新", "图四新增"),
                gallery.images().stream().map(GalleryContent.GalleryImage::title).toList());
        assertEquals(List.of(created.get(1), created.get(0)),
                List.of(gallery.images().get(0).id(), gallery.images().get(2).id()));

        NamedParameterJdbcTemplate racingJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("UPDATE content.gallery_image")) {
                    jdbc.update("DELETE FROM content.gallery_image WHERE id = ?", created.get(0));
                }
                return super.batchUpdate(sql, batchArgs);
            }
        };
        BusinessException conflict = assertThrows(BusinessException.class, () ->
                new JdbcGalleryContentWriter(racingJdbc).replaceImages(articleId, List.of(
                        image(created.get(1), IMAGE_IDS.get(1), 0, "仍存在"),
                        image(created.get(0), IMAGE_IDS.get(0), 1, "并发删除")
                )));
        assertEquals(409, conflict.getStatus());
    }

    @Test
    void approvalRequiresAtLeastOneReadyImage() {
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model(GalleryLayout.MASONRY, List.of())).articleId();
        assertFalse(administration.hasPublishableMedia(articleId, ArticleType.GALLERY));

        updates.update(articleId, AUTHOR_ID, 0, model(GalleryLayout.MASONRY, List.of(image(null, IMAGE_IDS.get(0), 0, null))));
        assertTrue(administration.hasPublishableMedia(articleId, ArticleType.GALLERY));

        jdbc.update("UPDATE content.media_asset SET status = 'FAILED' WHERE id = ?", IMAGE_IDS.get(0));
        assertFalse(administration.hasPublishableMedia(articleId, ArticleType.GALLERY));
    }

    private ContentArticleWriteModel model(GalleryLayout layout, List<ContentArticleWriteModel.GalleryImageWriteModel> images) {
        return new ContentArticleWriteModel(
                ArticleType.GALLERY, ArticleStatus.DRAFT, ArticleVisibility.PUBLIC, "图集投稿", null,
                "<p>说明</p>", List.of(), null, ContentRating.GENERAL, null, List.of(), List.of(),
                new ContentArticleWriteModel.GalleryWriteModel(layout, images)
        );
    }

    private ContentArticleWriteModel.GalleryImageWriteModel image(Long imageId, long assetId, int position, String title) {
        return new ContentArticleWriteModel.GalleryImageWriteModel(imageId, assetId, position, title, null, null);
    }

    private List<Long> imageRowIds() {
        return jdbc.queryForList(
                "SELECT id FROM content.gallery_image WHERE article_id = ? ORDER BY position", Long.class, articleId);
    }

    private void seed() {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR_ID, "gallery-author-" + AUTHOR_ID);
        for (int index = 0; index < IMAGE_IDS.size(); index++) {
            jdbc.update("""
                    INSERT INTO content.media_asset
                        (id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                         media_kind, mime_type, byte_size, sha256, status)
                    VALUES (?, ?, 's3', 'content', ?, ?, 'IMAGE', 'image/png', 100, ?, 'READY')
                    """, IMAGE_IDS.get(index), AUTHOR_ID, "gallery/" + index + ".png", index + ".png",
                    Integer.toHexString(index + 10).repeat(64).substring(0, 64));
        }
    }

    private void cleanup() {
        if (requestId != null) jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", requestId);
        if (articleId != null) jdbc.update("DELETE FROM content.article WHERE id = ?", articleId);
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?, ?, ?)", IMAGE_IDS.toArray());
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR_ID);
    }
}
