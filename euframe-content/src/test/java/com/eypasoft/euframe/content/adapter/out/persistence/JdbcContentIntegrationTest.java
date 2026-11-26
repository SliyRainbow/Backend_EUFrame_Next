package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.query.CachedContentArticleDetails;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.query.ArticleDetailViewAssembler;
import com.eypasoft.euframe.content.application.query.ArticleRevisionViewAssembler;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailQueryService;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;
import com.eypasoft.euframe.content.domain.model.VideoContent;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class JdbcContentIntegrationTest {

    private static final long ARTICLE_ID = 9_100_001L;
    private static final long TEST_USER_ID = 9_100_099L;
    private static final List<Long> ASSET_IDS = List.of(9_110_001L, 9_110_002L, 9_110_003L);

    private JdbcTemplate jdbc;
    private JdbcContentArticleReader articleReader;
    private JdbcMediaAssetReader assetReader;
    private Long createdArticleId;
    private UUID createRequestId;
    private UUID uploadSessionId;
    private Long uploadedAssetId;

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        articleReader = new JdbcContentArticleReader(namedJdbc);
        assetReader = new JdbcMediaAssetReader(namedJdbc, new ObjectMapper());
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void readsTheAggregateFromCanonicalPostgresqlSchemas() {
        var article = articleReader.findById(ARTICLE_ID).orElseThrow();
        var video = (VideoContent) article.content();

        assertEquals(2, video.episodes().size());
        assertEquals(1, video.episodes().getFirst().subtitles().size());
        assertEquals(7, article.statistics().views());
        assertEquals(List.of("integration"), article.tags());

        Map<Long, ?> assets = assetReader.findAllById(ASSET_IDS);
        assertEquals(3, assets.size());
        assertTrue(assets.containsKey(9_110_002L));

        var views = new ArticleDetailViewAssembler(assetReader,
                        com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset ->
                                new com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.AccessGrant(
                                "https://cdn.example/" + asset.storageKey(), Instant.parse("2026-07-19T01:00:00Z"))),
                        new JdbcArticleTaxonomyReader(new NamedParameterJdbcTemplate(jdbc.getDataSource())),
                        Optional.empty());
        var detailService = new ContentArticleDetailQueryService(articleReader, views,
                mock(ArticleRevisionPort.class), mock(ArticleRevisionViewAssembler.class),
                new CachedContentArticleDetails(articleReader, views),
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (workId, userId) -> false, user -> java.util.Optional.empty()),
                ContentPolicyTestFixture.allowingReads());
        ContentArticleDetailView detail = detailService.getPublicDetail(ARTICLE_ID).orElseThrow();
        var detailVideo = (ContentArticleDetailView.VideoContentView) detail.content();
        assertEquals("https://cdn.example/video/one.mp4", detailVideo.episodes().getFirst().source().url());
        assertEquals("zh-CN", detailVideo.episodes().getFirst().subtitles().getFirst().languageTag());
        assertTrue(new JdbcPublicVideoEpisodeAccessQuery(
                new NamedParameterJdbcTemplate(jdbc.getDataSource())
        ,
                ContentPolicyTestFixture.allowingReads()).isPubliclyAccessible(9_120_001L, ContentRating.GENERAL));
    }

    @Test
    void episodeAccessAppliesTheOwningArticleRating() {
        var access = new JdbcPublicVideoEpisodeAccessQuery(
                new NamedParameterJdbcTemplate(jdbc.getDataSource())
        ,
                ContentPolicyTestFixture.allowingReads());

        jdbc.update("UPDATE content.article SET content_rating = 'ADULT' WHERE id = ?", ARTICLE_ID);

        assertFalse(access.isPubliclyAccessible(9_120_001L, ContentRating.GENERAL));
        assertTrue(access.isPubliclyAccessible(9_120_001L, ContentRating.ADULT));
    }

    @Test
    void createsArticleAtomicallyAndReplaysTheSameIdempotencyKey() {
        JdbcCreateContentArticleAdapter writer = new JdbcCreateContentArticleAdapter(
                new NamedParameterJdbcTemplate(jdbc.getDataSource())
        );
        createRequestId = UUID.randomUUID();
        var model = new ContentArticleWriteModel(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                "jdbc-writer-integration", "Writer integration", "Summary", "<p>Body</p>", List.of(),
                null, ContentRating.GENERAL, Instant.parse("2026-07-19T00:00:00Z"),
                List.of("writer-integration"), List.of(),
                new ContentArticleWriteModel.VideoWriteModel(List.of(
                        new ContentArticleWriteModel.VideoEpisodeWriteModel(
                                "Episode", 0, ASSET_IDS.get(0), null, 1000L,
                                List.of(new ContentArticleWriteModel.VideoSubtitleWriteModel(
                                        ASSET_IDS.get(1), "zh-CN", "中文", SubtitleFormat.VTT, true, 0
                                ))
                        )
                ))
        );

        var created = writer.create(createRequestId, TEST_USER_ID, "d".repeat(64), model);
        createdArticleId = created.articleId();
        var replayed = writer.create(createRequestId, TEST_USER_ID, "d".repeat(64), model);

        assertEquals(created.articleId(), replayed.articleId());
        assertTrue(replayed.replayed());
        var stored = articleReader.findById(created.articleId()).orElseThrow();
        assertEquals("Writer integration", stored.title());
        assertEquals(1, ((VideoContent) stored.content()).episodes().size());
    }

    @Test
    void registersInspectedUploadAsReadyMediaAsset() {
        JdbcMediaUploadSessionAdapter uploads = new JdbcMediaUploadSessionAdapter(
                new NamedParameterJdbcTemplate(jdbc.getDataSource()), new ObjectMapper()
        );
        uploadSessionId = UUID.randomUUID();
        uploads.create(new MediaUploadSessionPort.NewSession(
                uploadSessionId, TEST_USER_ID, "local", "", "content/" + TEST_USER_ID + "/integration.png", "integration.png",
                MediaKind.IMAGE, "image/png", 8, Instant.now().plusSeconds(300)
        ), new MediaUploadSessionPort.UploadLimits(3, 20L * 1024 * 1024 * 1024));

        uploadedAssetId = registerUploadedAsset(uploads, new MediaUploadSessionPort.StoredMediaObject(
                null, "image/png", 8, "e".repeat(64), 1, 1, null, Map.of("probe", "integration")
        ));

        var asset = assetReader.findById(uploadedAssetId).orElseThrow();
        assertEquals("content/" + TEST_USER_ID + "/integration.png", asset.storageKey());
        assertEquals("READY", asset.status().name());
        assertEquals("integration", asset.technicalMetadata().get("probe"));
        assertEquals("COMPLETED", jdbc.queryForObject(
                "SELECT status FROM content.media_upload_session WHERE session_id = ?", String.class, uploadSessionId
        ));
        // 作品素材随作品发布才可见，不是公开素材
        assertEquals(false, jdbc.queryForObject(
                "SELECT publicly_readable FROM content.media_asset WHERE id = ?", Boolean.class, uploadedAssetId));
    }

    @Test
    void publicSiteImagesAreRegisteredAsPublicMaterial() {
        JdbcMediaUploadSessionAdapter uploads = new JdbcMediaUploadSessionAdapter(
                new NamedParameterJdbcTemplate(jdbc.getDataSource()), new ObjectMapper()
        );
        uploadSessionId = UUID.randomUUID();
        var created = uploads.create(new MediaUploadSessionPort.NewSession(
                uploadSessionId, TEST_USER_ID, "local", "", "content/" + TEST_USER_ID + "/avatar.png", "avatar.png",
                MediaKind.IMAGE, "image/png", 8, Instant.now().plusSeconds(300), null, UploadPurpose.PUBLIC_IMAGE
        ), new MediaUploadSessionPort.UploadLimits(3, 20L * 1024 * 1024 * 1024));
        assertEquals(UploadPurpose.PUBLIC_IMAGE, created.session().purpose());

        uploadedAssetId = registerUploadedAsset(uploads, new MediaUploadSessionPort.StoredMediaObject(
                null, "image/png", 8, "f".repeat(64), 64, 64, null, Map.of()
        ));

        // 头像、配图存好就是公开素材：谁都能经内容端点看到
        assertEquals(true, jdbc.queryForObject(
                "SELECT publicly_readable FROM content.media_asset WHERE id = ?", Boolean.class, uploadedAssetId));
        assertEquals(UploadPurpose.PUBLIC_IMAGE, uploads.get(uploadSessionId, TEST_USER_ID).purpose());
    }

    private long registerUploadedAsset(MediaUploadSessionPort uploads, MediaUploadSessionPort.StoredMediaObject object) {
        var dataSource = jdbc.getDataSource();
        var work = new JdbcMediaUploadWorkAdapter(new NamedParameterJdbcTemplate(dataSource), uploads);
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactions.executeWithoutResult(status -> uploads.markUploading(uploadSessionId, TEST_USER_ID, UploadStrategy.PROXY_MULTIPART,
                new InitiatedUpload(uploadSessionId.toString(), new StorageConstraints.PartLayout(object.byteSize(), 1))));
        var claim = transactions.execute(status -> work.beginCompletion(uploadSessionId, TEST_USER_ID).orElseThrow());
        return transactions.execute(status -> work.registerAsset(claim, object));
    }

    @Test
    void updatesWithOptimisticLockAndPreservesEpisodeIdentity() {
        JdbcUpdateContentArticleAdapter updater = new JdbcUpdateContentArticleAdapter(
                new NamedParameterJdbcTemplate(jdbc.getDataSource())
        );
        var model = new ContentArticleWriteModel(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                "jdbc-integration-updated", "Updated title", "Updated summary", "<p>Updated</p>", List.of(),
                null, ContentRating.GENERAL, Instant.parse("2026-07-19T00:00:00Z"), List.of("integration"), List.of(),
                new ContentArticleWriteModel.VideoWriteModel(List.of(
                        new ContentArticleWriteModel.VideoEpisodeWriteModel(
                                9_120_001L, "One updated", 1, ASSET_IDS.get(0), null, 1000L,
                                List.of(new ContentArticleWriteModel.VideoSubtitleWriteModel(
                                        ASSET_IDS.get(1), "zh-CN", "中文", SubtitleFormat.VTT, true, 0
                                ))
                        ),
                        new ContentArticleWriteModel.VideoEpisodeWriteModel(
                                9_120_002L, "Two updated", 0, ASSET_IDS.get(2), null, 2000L, List.of()
                        )
                ))
        );

        long version = updater.update(ARTICLE_ID, TEST_USER_ID, 0, model);

        assertEquals(1, version);
        assertEquals("Updated title", articleReader.findById(ARTICLE_ID).orElseThrow().title());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.video_episode WHERE id = 9120001 AND article_id = ?", Integer.class, ARTICLE_ID
        ));
        assertThrows(BusinessException.class, () -> updater.update(ARTICLE_ID, TEST_USER_ID, 0, model));
    }

    private void seed() {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, TEST_USER_ID, "content-aggregate-it-" + TEST_USER_ID);
        jdbc.batchUpdate("""
                INSERT INTO content.media_asset
                    (id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                     media_kind, mime_type, byte_size, sha256, duration_ms, status)
                VALUES (?, ?, 's3', 'content', ?, ?, ?, ?, 100, ?, ?, 'READY')
                """, List.of(
                new Object[]{ASSET_IDS.get(0), TEST_USER_ID, "video/one.mp4", "one.mp4", "VIDEO", "video/mp4", "a".repeat(64), 1000L},
                new Object[]{ASSET_IDS.get(1), TEST_USER_ID, "subtitle/one.vtt", "one.vtt", "SUBTITLE", "text/vtt", "b".repeat(64), null},
                new Object[]{ASSET_IDS.get(2), TEST_USER_ID, "video/two.mp4", "two.mp4", "VIDEO", "video/mp4", "c".repeat(64), 2000L}
        ));
        jdbc.update("""
                INSERT INTO content.article
                    (id, author_id, article_type, status, visibility, slug, title, body_html, published_at)
                VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'PUBLIC', 'jdbc-integration', 'JDBC integration', '<p>Body</p>', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, TEST_USER_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, 7, 2)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (9100001, 'integration', 'integration')");
        jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, 9100001, 0)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.video_episode (id, article_id, title, position, video_asset_id)
                VALUES (9120001, ?, 'One', 0, ?), (9120002, ?, 'Two', 1, ?)
                """, ARTICLE_ID, ASSET_IDS.get(0), ARTICLE_ID, ASSET_IDS.get(2));
        jdbc.update("""
                INSERT INTO content.video_subtitle
                    (id, episode_id, asset_id, language_tag, subtitle_format, is_default, position)
                VALUES (9130001, 9120001, ?, 'zh-CN', 'VTT', TRUE, 0)
                """, ASSET_IDS.get(1));
    }

    private void cleanup() {
        if (uploadSessionId != null) jdbc.update("DELETE FROM content.media_upload_session WHERE session_id = ?", uploadSessionId);
        if (uploadedAssetId != null) jdbc.update("DELETE FROM content.media_asset WHERE id = ?", uploadedAssetId);
        if (createRequestId != null) jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", createRequestId);
        if (createdArticleId != null) jdbc.update("DELETE FROM content.article WHERE id = ?", createdArticleId);
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.tag WHERE id = 9100001");
        jdbc.update("DELETE FROM content.tag WHERE normalized_name = 'writer-integration'");
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?, ?)", ASSET_IDS.toArray());
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", TEST_USER_ID);
    }
}
