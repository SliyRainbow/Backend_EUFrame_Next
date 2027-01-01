package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ForumImageCatalog.Scope;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
import com.eypasoft.euframe.content.application.query.OwnedMediaAssetQueryService;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcOwnedMediaAssetCatalogIntegrationTest {
    private static final long OWNER_ID = 9_720_001L;
    private static final long OTHER_OWNER_ID = 9_720_002L;
    private static final long FIRST_ID = 9_730_001L;
    private static final long SECOND_ID = 9_730_002L;
    private static final long THIRD_ID = 9_730_003L;
    private static final long FAILED_ID = 9_730_004L;
    private static final long OTHER_OWNER_ASSET_ID = 9_730_005L;

    private JdbcTemplate jdbc;
    private JdbcOwnedMediaAssetReader reader;
    private OwnedMediaAssetQueryService service;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        reader = new JdbcOwnedMediaAssetReader(new NamedParameterJdbcTemplate(dataSource));
        service = new OwnedMediaAssetQueryService(reader);
        cleanup();
        seedUsers();
        seedAssets();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void keysetPagesAreStableWithoutDuplicatesAndDefaultToReady() {
        MediaAssetCatalogView.Page first = service.list(OWNER_ID, null, null, null, 2);

        assertEquals(List.of(Long.toString(THIRD_ID), Long.toString(SECOND_ID)), ids(first));
        assertNotNull(first.nextCursor());
        assertTrue(first.items().getFirst().previewable());

        MediaAssetCatalogView.Page second = service.list(OWNER_ID, null, null, first.nextCursor(), 2);

        assertEquals(List.of(Long.toString(FIRST_ID)), ids(second));
        assertNull(second.nextCursor());
        List<String> all = new ArrayList<>(ids(first));
        all.addAll(ids(second));
        assertEquals(all.size(), all.stream().distinct().count());
        assertFalse(all.contains(Long.toString(FAILED_ID)));
        assertFalse(all.contains(Long.toString(OTHER_OWNER_ASSET_ID)));
    }

    @Test
    void filtersKindAndExplicitStatus() {
        MediaAssetCatalogView.Page readyImages = service.list(
                OWNER_ID, MediaKind.IMAGE, MediaAssetStatus.READY, null, 30);
        MediaAssetCatalogView.Page failedVideos = service.list(
                OWNER_ID, MediaKind.VIDEO, MediaAssetStatus.FAILED, null, 30);

        assertEquals(List.of(Long.toString(THIRD_ID), Long.toString(FIRST_ID)), ids(readyImages));
        assertEquals(List.of(Long.toString(FAILED_ID)), ids(failedVideos));
        assertFalse(failedVideos.items().getFirst().previewable());
    }

    @Test
    void forumPickerLimitsPublicImagesToTheTopicOrOperatorAndBindsTheCursor() {
        long topicId = 9_750_001L;
        jdbc.update("UPDATE content.media_asset SET publicly_readable = true WHERE id IN (?, ?, ?)",
                FIRST_ID, THIRD_ID, OTHER_OWNER_ASSET_ID);
        jdbc.update("""
                INSERT INTO content.site_media_reference (source_kind, source_id, asset_id) VALUES
                    ('forum.topic', ?, ?), ('forum.topic', ?, ?), ('forum.topic', ?, ?), ('forum.reply', ?, ?)
                """, Long.toString(topicId), FIRST_ID, Long.toString(topicId), OTHER_OWNER_ASSET_ID,
                Long.toString(topicId + 1), THIRD_ID, Long.toString(topicId), THIRD_ID);

        assertEquals(List.of(Long.toString(THIRD_ID), Long.toString(FIRST_ID)),
                ids(service.listTopicImages(topicId, OWNER_ID, Scope.SELF, null, null, 30)));
        var first = service.listTopicImages(topicId, OWNER_ID, Scope.TOPIC, "", null, 1);
        assertEquals(List.of(Long.toString(OTHER_OWNER_ASSET_ID)), ids(first));
        String cursor = first.nextCursor();
        assertNotNull(cursor);
        assertEquals(List.of(Long.toString(FIRST_ID)),
                ids(service.listTopicImages(topicId, OWNER_ID, Scope.TOPIC, null, cursor, 1)));
        assertThrows(BusinessException.class,
                () -> service.listTopicImages(topicId, OWNER_ID, Scope.SELF, null, cursor, 1));
        assertThrows(BusinessException.class,
                () -> service.listTopicImages(topicId + 1, OWNER_ID, Scope.TOPIC, null, cursor, 1));
        assertThrows(BusinessException.class,
                () -> service.listTopicImages(topicId, OTHER_OWNER_ID, Scope.TOPIC, null, cursor, 1));
        assertEquals(List.of(Long.toString(FIRST_ID)),
                ids(service.listTopicImages(topicId, OWNER_ID, Scope.TOPIC, " FIRST ", null, 30)));
        jdbc.update("UPDATE content.media_asset SET publicly_readable = false WHERE id = ?", FIRST_ID);
        assertEquals(List.of(Long.toString(THIRD_ID)),
                ids(service.listTopicImages(topicId, OWNER_ID, Scope.SELF, null, null, 30)));
        assertEquals(List.of(Long.toString(OTHER_OWNER_ASSET_ID)),
                ids(service.listTopicImages(topicId, OWNER_ID, Scope.TOPIC, null, null, 30)));
    }

    @Test
    void lookupPreservesRequestOrderAndDoesNotLeakOtherOwners() {
        List<MediaAssetCatalogView.Summary> found = service.lookup(OWNER_ID, List.of(
                Long.toString(SECOND_ID), Long.toString(OTHER_OWNER_ASSET_ID), Long.toString(FIRST_ID)));

        assertEquals(List.of(Long.toString(SECOND_ID), Long.toString(FIRST_ID)),
                found.stream().map(MediaAssetCatalogView.Summary::id).toList());
    }

    @Test
    void rejectsOversizedLookupAndMalformedOrMismatchedCursors() {
        assertThrows(BusinessException.class, () -> service.lookup(
                OWNER_ID, java.util.stream.LongStream.rangeClosed(1, 101).mapToObj(Long::toString).toList()));
        assertThrows(BusinessException.class,
                () -> service.list(OWNER_ID, null, null, "not+a+base64url+cursor", 30));

        String cursor = service.list(OWNER_ID, MediaKind.IMAGE, null, null, 1).nextCursor();
        assertNotNull(cursor);
        assertThrows(BusinessException.class,
                () -> service.list(OTHER_OWNER_ID, MediaKind.IMAGE, null, cursor, 1));
        assertThrows(BusinessException.class,
                () -> service.list(OWNER_ID, MediaKind.VIDEO, null, cursor, 1));
        assertThrows(BusinessException.class,
                () -> service.list(OWNER_ID, MediaKind.IMAGE, null, "A".repeat(257), 1));
    }

    @Test
    void summarySerializationContainsOnlyThePublicCatalogContract() throws Exception {
        ObjectMapper objectMapper = JsonMapper.builder().build();
        String json = objectMapper.writeValueAsString(
                service.lookup(OWNER_ID, List.of(Long.toString(FIRST_ID))).getFirst());

        assertEquals(
                "{\"id\":\"9730001\",\"originalFilename\":\"first.jpg\",\"kind\":\"IMAGE\","
                        + "\"mimeType\":\"image/jpeg\",\"byteSize\":101,\"width\":640,\"height\":480,"
                        + "\"durationMs\":null,\"status\":\"READY\",\"createdAt\":\"2026-08-06T10:00:00Z\","
                        + "\"previewable\":true,\"inUse\":false}",
                json);
    }

    @Test
    void filtersByFilenameKeywordWithEscapedWildcardsAndCursorGuard() {
        long literalWildcardId = 9_730_010L;
        long decoyId = 9_730_011L;
        insertAsset(literalWildcardId, OWNER_ID, "100%_ep!01.ass", "SUBTITLE", "text/x-ssa",
                512, null, null, null, "READY", Instant.parse("2026-08-06T14:00:00Z"));
        insertAsset(decoyId, OWNER_ID, "100X9epX01.ass", "SUBTITLE", "text/x-ssa",
                512, null, null, null, "READY", Instant.parse("2026-08-06T15:00:00Z"));

        MediaAssetCatalogView.Page matched = service.list(
                OWNER_ID, MediaKind.SUBTITLE, MediaAssetStatus.READY, "100%_EP!01", null, 30);
        assertEquals(List.of(Long.toString(literalWildcardId)), ids(matched));

        String cursor = service.list(OWNER_ID, null, MediaAssetStatus.READY, "first", null, 1).nextCursor();
        if (cursor != null) {
            assertThrows(BusinessException.class,
                    () -> service.list(OWNER_ID, null, MediaAssetStatus.READY, "second", cursor, 1));
        }
    }

    @Test
    void authorWorkIsolationExcludesPublicSiteImagesPrivateThemeAndOtherDraftOrPrivateArticles() {
        long targetArticleId = 9_740_001L;
        long otherDraftArticleId = 9_740_002L;
        long otherPrivateArticleId = 9_740_003L;
        long attachedCoverId = 9_730_020L;
        long publicAvatarId = 9_730_021L;
        long draftCoverId = 9_730_022L;
        long privateCoverId = 9_730_023L;
        long themeReferenceId = 9_730_024L;

        insertAsset(attachedCoverId, OWNER_ID, "target-cover.png", "IMAGE", "image/png",
                400, 800, 450, null, "READY", Instant.parse("2026-08-07T10:00:00Z"));
        insertAsset(publicAvatarId, OWNER_ID, "avatar.png", "IMAGE", "image/png",
                200, 200, 200, null, "READY", Instant.parse("2026-08-07T11:00:00Z"));
        jdbc.update("UPDATE content.media_asset SET publicly_readable = true WHERE id = ?", publicAvatarId);
        insertAsset(draftCoverId, OWNER_ID, "secret-draft.png", "IMAGE", "image/png",
                400, 800, 450, null, "READY", Instant.parse("2026-08-07T12:00:00Z"));
        insertAsset(privateCoverId, OWNER_ID, "secret-private.png", "IMAGE", "image/png",
                400, 800, 450, null, "READY", Instant.parse("2026-08-07T13:00:00Z"));
        insertAsset(themeReferenceId, OWNER_ID, "theme-bg.png", "IMAGE", "image/png",
                400, 800, 450, null, "READY", Instant.parse("2026-08-07T14:00:00Z"));
        jdbc.update("INSERT INTO content.site_media_reference (source_kind, source_id, asset_id) VALUES ('theme.user_theme', ?, ?)",
                Long.toString(OWNER_ID), themeReferenceId);

        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, cover_asset_id, content_rating, published_at
                ) VALUES
                    (?, ?, 'GALLERY', 'PUBLISHED', 'PUBLIC', '目标作品', '', ?, 'GENERAL', CURRENT_TIMESTAMP),
                    (?, ?, 'GALLERY', 'DRAFT', 'PUBLIC', '未提交草稿', '', ?, 'GENERAL', NULL),
                    (?, ?, 'GALLERY', 'PUBLISHED', 'PRIVATE', '私密作品', '', ?, 'GENERAL', CURRENT_TIMESTAMP)
                """,
                targetArticleId, OWNER_ID, attachedCoverId,
                otherDraftArticleId, OWNER_ID, draftCoverId,
                otherPrivateArticleId, OWNER_ID, privateCoverId);

        List<OwnedMediaAssetReader.SummaryRow> rows = reader.findOwned(new OwnedMediaAssetReader.Query(
                OWNER_ID, List.of(MediaKind.IMAGE), MediaAssetStatus.READY, null,
                targetArticleId, true, null, 30));
        List<Long> returnedIds = rows.stream().map(OwnedMediaAssetReader.SummaryRow::id).toList();

        assertEquals(List.of(attachedCoverId, THIRD_ID, FIRST_ID), returnedIds);
        assertTrue(rows.getFirst().usedInArticle());
        assertTrue(rows.getFirst().inUse());
        assertFalse(rows.get(1).usedInArticle());
        assertFalse(rows.get(1).inUse());
    }

    @Test
    void authorWorkIsolationExcludesNonWorkUploadSessionAssetsAndIlikeHandlesNullFilenames() {
        long targetArticleId = 9_740_010L;
        long privateSessionAssetId = 9_730_030L;
        long nullFilenameAssetId = 9_730_031L;

        insertAsset(privateSessionAssetId, OWNER_ID, "private-session.png", "IMAGE", "image/png",
                300, 400, 400, null, "READY", Instant.parse("2026-08-07T15:00:00Z"));
        insertAsset(nullFilenameAssetId, OWNER_ID, null, "IMAGE", "image/png",
                300, 400, 400, null, "READY", Instant.parse("2026-08-07T16:00:00Z"));
        jdbc.update("""
                INSERT INTO content.media_upload_session (
                    session_id, owner_id, storage_location_code, bucket_name, storage_key,
                    original_filename, media_kind, expected_mime_type, expected_size,
                    status, expires_at, asset_id, completed_at, purpose
                ) VALUES (
                    '00000000-0000-0000-0000-000009730030'::uuid, ?, 'local', '', ?,
                    'private-session.png', 'IMAGE', 'image/png', 300,
                    'COMPLETED', CURRENT_TIMESTAMP + INTERVAL '1 hour', ?, CURRENT_TIMESTAMP, 'PRIVATE_IMAGE'
                )
                """, OWNER_ID, "catalog/" + OWNER_ID + "/" + privateSessionAssetId, privateSessionAssetId);
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, cover_asset_id, content_rating, published_at
                ) VALUES (?, ?, 'GALLERY', 'PUBLISHED', 'PUBLIC', '隔离测试作品', '', NULL, 'GENERAL', CURRENT_TIMESTAMP)
                """, targetArticleId, OWNER_ID);

        List<OwnedMediaAssetReader.SummaryRow> isolated = reader.findOwned(new OwnedMediaAssetReader.Query(
                OWNER_ID, List.of(MediaKind.IMAGE), MediaAssetStatus.READY, null,
                targetArticleId, true, null, 30));
        List<Long> isolatedIds = isolated.stream().map(OwnedMediaAssetReader.SummaryRow::id).toList();
        assertFalse(isolatedIds.contains(privateSessionAssetId));
        assertTrue(isolatedIds.contains(nullFilenameAssetId));

        List<OwnedMediaAssetReader.SummaryRow> keywordMatched = reader.findOwned(new OwnedMediaAssetReader.Query(
                OWNER_ID, List.of(MediaKind.IMAGE), MediaAssetStatus.READY, "THIRD",
                null, false, null, 30));
        assertEquals(List.of(THIRD_ID), keywordMatched.stream().map(OwnedMediaAssetReader.SummaryRow::id).toList());
    }

    @Test
    void explainAnalyzeVerifiesDeferredUsageProbesAndIndexUsage() {
        long targetArticleId = 9_740_020L;
        for (int i = 0; i < 10; i++) {
            long id = 9_730_100L + i;
            insertAsset(id, OWNER_ID, "explain-sample-" + i + ".png", "IMAGE", "image/png",
                    128, 100, 100, null, "READY", Instant.parse("2026-08-08T10:00:00Z").plusSeconds(i));
        }
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, cover_asset_id, content_rating, published_at
                ) VALUES (?, ?, 'GALLERY', 'PUBLISHED', 'PUBLIC', '计划验证作品', '', NULL, 'GENERAL', CURRENT_TIMESTAMP)
                """, targetArticleId, OWNER_ID);

        int limit = 2;
        String deferredPlan = String.join("\n", jdbc.queryForList("""
                EXPLAIN (ANALYZE, BUFFERS)
                WITH page AS MATERIALIZED (
                    SELECT asset.id, asset.original_filename, asset.media_kind, asset.mime_type, asset.byte_size,
                           asset.width, asset.height, asset.duration_ms, asset.status, asset.created_at
                    FROM content.media_asset asset
                    WHERE asset.owner_id = ? AND asset.status = 'READY'
                    ORDER BY asset.created_at DESC, asset.id DESC
                    LIMIT ?
                )
                SELECT asset.id,
                       """ + MediaAssetUsageSql.IN_USE + """
                       AS in_use
                FROM page asset
                ORDER BY asset.created_at DESC, asset.id DESC
                """, String.class, OWNER_ID, limit));

        assertTrue(deferredPlan.contains("CTE Scan on page"), deferredPlan);
        assertTrue(deferredPlan.contains("SubPlan"), deferredPlan);
        var matcher = java.util.regex.Pattern.compile("loops=(\\d+)").matcher(deferredPlan);
        int maxLoops = 0;
        while (matcher.find()) {
            maxLoops = Math.max(maxLoops, Integer.parseInt(matcher.group(1)));
        }
        assertTrue(maxLoops <= limit, "Expected all IN_USE subplans to run at most LIMIT=" + limit
                + " times, got maxLoops=" + maxLoops + "\n" + deferredPlan);

        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource()));
        String sessionIndexPlan = tx.execute(status -> {
            jdbc.execute("SET LOCAL enable_seqscan = off");
            return String.join("\n", jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT asset.id
                    FROM content.media_asset asset
                    WHERE asset.owner_id = ?
                      AND asset.status = 'READY'
                      AND NOT EXISTS (
                          SELECT 1 FROM content.media_upload_session mus
                          WHERE mus.owner_id = asset.owner_id
                            AND mus.asset_id = asset.id
                            AND mus.purpose <> 'WORK'
                      )
                    ORDER BY asset.created_at DESC, asset.id DESC
                    LIMIT 5
                    """, String.class, OWNER_ID));
        });
        String filenameIndexPlan = tx.execute(status -> {
            jdbc.execute("SET LOCAL enable_seqscan = off");
            return String.join("\n", jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT asset.id
                    FROM content.media_asset asset
                    WHERE asset.original_filename ILIKE '%explain-sample%' ESCAPE '\\'
                    ORDER BY asset.created_at DESC, asset.id DESC
                    LIMIT 5
                    """, String.class));
        });

        assertNotNull(sessionIndexPlan);
        assertNotNull(filenameIndexPlan);
        assertTrue(sessionIndexPlan.contains("idx_media_upload_session_owner_asset_non_work"), sessionIndexPlan);
        assertTrue(filenameIndexPlan.contains("idx_media_asset_original_filename_trgm"), filenameIndexPlan);
    }

    private List<String> ids(MediaAssetCatalogView.Page page) {
        return page.items().stream().map(MediaAssetCatalogView.Summary::id).toList();
    }

    private void seedUsers() {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status, created_at, updated_at, version, token_version
                ) VALUES
                    (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0),
                    (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, OWNER_ID, "media-catalog-owner-" + OWNER_ID,
                OTHER_OWNER_ID, "media-catalog-owner-" + OTHER_OWNER_ID);
    }

    private void seedAssets() {
        insertAsset(FIRST_ID, OWNER_ID, "first.jpg", "IMAGE", "image/jpeg", 101, 640, 480,
                null, "READY", Instant.parse("2026-08-06T10:00:00Z"));
        insertAsset(SECOND_ID, OWNER_ID, "second.mp4", "VIDEO", "video/mp4", 202, 1920, 1080,
                20_000L, "READY", Instant.parse("2026-08-06T10:00:00Z"));
        insertAsset(THIRD_ID, OWNER_ID, "third.png", "IMAGE", "image/png", 303, 800, 600,
                null, "READY", Instant.parse("2026-08-06T11:00:00Z"));
        insertAsset(FAILED_ID, OWNER_ID, "failed.mp4", "VIDEO", "video/mp4", 404, null, null,
                null, "FAILED", Instant.parse("2026-08-06T12:00:00Z"));
        insertAsset(OTHER_OWNER_ASSET_ID, OTHER_OWNER_ID, "private.png", "IMAGE", "image/png", 505,
                320, 240, null, "READY", Instant.parse("2026-08-06T13:00:00Z"));
    }

    private void insertAsset(
            long id,
            long ownerId,
            String filename,
            String kind,
            String mimeType,
            long byteSize,
            Integer width,
            Integer height,
            Long durationMs,
            String status,
            Instant createdAt
    ) {
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, mime_type, byte_size, sha256, width, height, duration_ms, status,
                    metadata, created_at, updated_at, version
                ) VALUES (?, ?, 'local', '', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, 0)
                """, id, ownerId, "catalog/" + ownerId + "/" + id, filename, kind, mimeType, byteSize,
                Long.toHexString(id).repeat(64).substring(0, 64), width, height, durationMs, status,
                "{\"storageClass\":\"secret\"}", java.time.OffsetDateTime.ofInstant(createdAt, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(createdAt, java.time.ZoneOffset.UTC));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.site_media_reference WHERE source_kind IN ('forum.topic', 'forum.reply') "
                + "AND source_id IN ('9750001', '9750002')");
        jdbc.update("DELETE FROM content.site_media_reference WHERE source_kind = 'theme.user_theme' AND source_id = ?",
                Long.toString(OWNER_ID));
        jdbc.update("DELETE FROM content.article WHERE author_id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
        jdbc.update("DELETE FROM content.media_upload_session WHERE owner_id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE owner_id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
    }
}
