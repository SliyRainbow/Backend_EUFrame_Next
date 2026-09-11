package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.application.query.MediaAssetCatalogView;
import com.eypasoft.euframe.content.application.query.OwnedMediaAssetQueryService;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private OwnedMediaAssetQueryService service;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        service = new OwnedMediaAssetQueryService(
                new JdbcOwnedMediaAssetReader(new NamedParameterJdbcTemplate(dataSource)));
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
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        objectMapper.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String json = objectMapper.writeValueAsString(
                service.lookup(OWNER_ID, List.of(Long.toString(FIRST_ID))).getFirst());

        assertEquals(
                "{\"id\":\"9730001\",\"originalFilename\":\"first.jpg\",\"kind\":\"IMAGE\","
                        + "\"mimeType\":\"image/jpeg\",\"byteSize\":101,\"width\":640,\"height\":480,"
                        + "\"durationMs\":null,\"status\":\"READY\",\"createdAt\":\"2026-08-06T10:00:00Z\","
                        + "\"previewable\":true}",
                json);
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
                    id, owner_id, storage_provider, bucket_name, storage_key, original_filename,
                    media_kind, mime_type, byte_size, sha256, width, height, duration_ms, status,
                    metadata, created_at, updated_at, version
                ) VALUES (?, ?, 'LOCAL', '', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, 0)
                """, id, ownerId, "catalog/" + ownerId + "/" + id, filename, kind, mimeType, byteSize,
                Long.toHexString(id).repeat(64).substring(0, 64), width, height, durationMs, status,
                "{\"storageClass\":\"secret\"}", java.time.OffsetDateTime.ofInstant(createdAt, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(createdAt, java.time.ZoneOffset.UTC));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.media_asset WHERE owner_id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", OWNER_ID, OTHER_OWNER_ID);
    }
}
