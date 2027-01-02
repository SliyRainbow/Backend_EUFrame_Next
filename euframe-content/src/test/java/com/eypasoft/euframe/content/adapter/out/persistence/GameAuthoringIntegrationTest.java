package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.GameDownloadLinkReader;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GameContent;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 游戏投稿的持久化：版本、资源文件、网盘链接的稳定 id 原位更新，跨版本挪动，链接发放门禁与审核放行条件。 */
class GameAuthoringIntegrationTest {

    private static final long AUTHOR_ID = 9_873_001L;
    private static final long READER_ID = 9_873_002L;
    private static final List<Long> PACKAGE_ASSETS = List.of(9_873_101L, 9_873_102L, 9_873_103L);
    private static final String REQUEST_HASH = "d".repeat(64);
    private static final String BAIDU = "https://pan.baidu.com/s/1abc";

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcCreateContentArticleAdapter creates;
    private JdbcUpdateContentArticleAdapter updates;
    private JdbcContentArticleReader reader;
    private JdbcContentAdministrationAdapter administration;
    private JdbcGameDownloadLinkReader links;
    private JdbcMediaAssetVisibilityReader visibility;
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
        links = new JdbcGameDownloadLinkReader(namedJdbc);
        visibility = new JdbcMediaAssetVisibilityReader(namedJdbc);
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void storesReleasesWithTheirFilesAndLinksInOrder() {
        create(ArticleStatus.DRAFT, List.of(
                release(null, "1.0", 0, List.of(pkg(null, 0, 0, "本体"), pkg(null, 1, 1, "中文语言包")), List.of(link(null, 0))),
                release(null, null, 1, List.of(pkg(null, 2, 0, null)), List.of())
        ));

        GameContent game = game();
        assertEquals("Studio", game.developer());
        assertEquals(List.of("1.0", "(未标注)"), game.releases().stream()
                .map(release -> release.versionName() == null ? "(未标注)" : release.versionName()).toList());
        GameContent.GameRelease first = game.releases().getFirst();
        assertEquals(List.of("本体", "中文语言包"), first.packages().stream().map(GameContent.GamePackage::label).toList());
        assertEquals(GamePlatform.WINDOWS, first.packages().getFirst().platform());
        assertEquals(GameArchitecture.X64, first.packages().getFirst().architecture());
        assertEquals(BAIDU, first.links().getFirst().url());
        assertEquals("x1y2", first.links().getFirst().extractionCode());
        assertEquals(3L, jdbc.queryForObject(
                "SELECT count(*) FROM content.article_media WHERE article_id = ? AND role = 'GAME_PACKAGE'", Long.class, articleId));
    }

    @Test
    void readsAuthoredPromotionalMediaInOrderAndRetainsItWhenTheAuthorEditsDownloads() {
        create(ArticleStatus.DRAFT, List.of(release(null, "1.0", 0, List.of(pkg(null, 0, 0, "Game")), List.of())));
        jdbc.update("UPDATE content.media_asset SET media_kind='IMAGE',mime_type='image/png' WHERE id=?", PACKAGE_ASSETS.get(1));
        jdbc.update("UPDATE content.media_asset SET media_kind='VIDEO',mime_type='video/mp4' WHERE id=?", PACKAGE_ASSETS.get(2));
        jdbc.update("INSERT INTO content.article_asset(article_id,asset_id,asset_role,position,caption) VALUES(?,?,'PROMOTION',1,'Trailer')",
                articleId, PACKAGE_ASSETS.get(2));
        jdbc.update("INSERT INTO content.article_asset(article_id,asset_id,asset_role,position,caption) VALUES(?,?,'PROMOTION',0,'Screenshot')",
                articleId, PACKAGE_ASSETS.get(1));
        jdbc.update("INSERT INTO content.article_asset(article_id,asset_id,asset_role,position) VALUES(?,?,'SOURCE',0)", articleId, PACKAGE_ASSETS.get(0));
        assertEquals(List.of(PACKAGE_ASSETS.get(1), PACKAGE_ASSETS.get(2)), game().media().stream().map(GameContent.GameMedia::assetId).toList());
        long releaseId = game().releases().getFirst().id();
        update(0, List.of(release(releaseId, "1.1", 0, List.of(pkg(game().releases().getFirst().packages().getFirst().id(), 0, 0, "Game")), List.of())));
        assertEquals(List.of("Screenshot", "Trailer"), game().media().stream().map(GameContent.GameMedia::label).toList());
        assertEquals(2L, jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE article_id=? AND role='PROMOTION'", Long.class, articleId));
    }

    @Test
    void writesReordersAndExposesShowcaseMediaInlineRespectingArticleRatingAndHiddenBodyBlocks() {
        jdbc.update("UPDATE content.media_asset SET media_kind='VIDEO',mime_type='video/mp4' WHERE id=?", PACKAGE_ASSETS.get(1));
        jdbc.update("UPDATE content.media_asset SET media_kind='IMAGE',mime_type='image/png' WHERE id=?", PACKAGE_ASSETS.get(2));
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, new ContentArticleWriteModel(
                ArticleType.GAME, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "展示轮播游戏", null,
                "<p>公开介绍</p><div data-hide='pass'><p>通行证隐藏彩蛋</p></div>", List.of(), null,
                ContentRating.ADULT, Instant.now(), List.of(), List.of(),
                new ContentArticleWriteModel.GameWriteModel("Studio", "Godot", LocalDate.of(2025, 5, 1),
                        List.of(release(null, "1.0", 0, List.of(pkg(null, 0, 0, "本体")), List.of())),
                        List.of(
                                new ContentArticleWriteModel.GameMediaWriteModel(PACKAGE_ASSETS.get(1), 0, "实机演示"),
                                new ContentArticleWriteModel.GameMediaWriteModel(PACKAGE_ASSETS.get(2), 1, "主菜单截图")
                        ))
        )).articleId();

        assertEquals(List.of(PACKAGE_ASSETS.get(1), PACKAGE_ASSETS.get(2)),
                game().media().stream().map(GameContent.GameMedia::assetId).toList());
        assertEquals(List.of("实机演示", "主菜单截图"),
                game().media().stream().map(GameContent.GameMedia::label).toList());

        // ADULT 作品未持通行证不可读，持 ADULT 评级时即使正文含无关 data-hide 或同时存在下载记录也允许首屏内联读取
        jdbc.update("INSERT INTO content.article_download(article_id, asset_id, policy, position) VALUES (?, ?, 'DISABLED', 0)",
                articleId, PACKAGE_ASSETS.get(1));
        assertTrue(visibility.readableReferences(PACKAGE_ASSETS.get(1), ContentRating.GENERAL, READER_ID).isEmpty());
        var refs = visibility.readableReferences(PACKAGE_ASSETS.get(1), ContentRating.ADULT, READER_ID);
        assertEquals(1, refs.size());
        assertTrue(refs.getFirst().inlinePublic());

        long releaseId = game().releases().getFirst().id();
        long pkgId = game().releases().getFirst().packages().getFirst().id();
        updates.update(articleId, AUTHOR_ID, 0, new ContentArticleWriteModel(
                ArticleType.GAME, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, "展示轮播游戏", null,
                "<p>公开介绍</p>", List.of(), null, ContentRating.GENERAL, Instant.now(), List.of(), List.of(),
                new ContentArticleWriteModel.GameWriteModel("Studio", "Godot", LocalDate.of(2025, 5, 1),
                        List.of(release(releaseId, "1.0", 0, List.of(pkg(pkgId, 0, 0, "本体")), List.of())),
                        List.of(new ContentArticleWriteModel.GameMediaWriteModel(PACKAGE_ASSETS.get(2), 0, "单张截图")))
        ));
        assertEquals(List.of(PACKAGE_ASSETS.get(2)), game().media().stream().map(GameContent.GameMedia::assetId).toList());
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE article_id=? AND role='PROMOTION'", Long.class, articleId));
    }

    @Test
    void keepsStableIdsWhileMovingFilesBetweenReleasesRenamingAndRemovingReleases() {
        create(ArticleStatus.DRAFT, List.of(
                release(null, "1.0", 0, List.of(pkg(null, 0, 0, "本体")), List.of(link(null, 0))),
                release(null, "0.9", 1, List.of(pkg(null, 1, 0, "旧版")), List.of())
        ));
        GameContent before = game();
        long release10 = before.releases().get(0).id();
        long release09 = before.releases().get(1).id();
        long package10 = before.releases().get(0).packages().getFirst().id();
        long package09 = before.releases().get(1).packages().getFirst().id();
        long linkId = before.releases().get(0).links().getFirst().id();

        // 删掉 1.0、把 0.9 改名为 1.0 并挪到最前；1.0 的文件与链接挪进新建的 2.0
        update(0, List.of(
                release(release09, "1.0", 0, List.of(pkg(package09, 1, 0, "旧版")), List.of()),
                release(null, "2.0", 1, List.of(pkg(package10, 0, 0, "本体"), pkg(null, 2, 1, "新增")), List.of(link(linkId, 0)))
        ));

        GameContent after = game();
        assertEquals(List.of(release09), after.releases().stream().limit(1).map(GameContent.GameRelease::id).toList());
        assertEquals("1.0", after.releases().get(0).versionName());
        GameContent.GameRelease release20 = after.releases().get(1);
        assertEquals("2.0", release20.versionName());
        assertEquals(package10, release20.packages().getFirst().id());
        assertEquals(linkId, release20.links().getFirst().id());
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM content.game_release WHERE id = ?", Long.class, release10));
        assertEquals(3L, jdbc.queryForObject(
                "SELECT count(*) FROM content.article_media WHERE article_id = ? AND role = 'GAME_PACKAGE'", Long.class, articleId));
    }

    @Test
    void rejectsChildIdsThatBelongToAnotherGame() {
        create(ArticleStatus.DRAFT, List.of(release(null, "1.0", 0, List.of(pkg(null, 0, 0, null)), List.of())));

        assertThrows(BusinessException.class, () -> update(0,
                List.of(release(null, "1.0", 0, List.of(pkg(9_873_999L, 0, 0, null)), List.of()))));
        assertThrows(BusinessException.class, () -> update(0,
                List.of(release(9_873_998L, "1.0", 0, List.of(), List.of()))));
    }

    @Test
    void rejectsSpecifiedChildIdsWhenCreatingGame() {
        assertThrows(BusinessException.class, () -> create(ArticleStatus.DRAFT,
                List.of(release(9_873_991L, "1.0", 0, List.of(), List.of()))));
        jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", requestId);
        assertThrows(BusinessException.class, () -> create(ArticleStatus.DRAFT,
                List.of(release(null, "1.0", 0, List.of(pkg(9_873_992L, 0, 0, "非法")), List.of()))));
        jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", requestId);
        assertThrows(BusinessException.class, () -> create(ArticleStatus.DRAFT,
                List.of(release(null, "1.0", 0, List.of(), List.of(link(9_873_993L, 0))))));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM content.game_release gr JOIN content.article a ON a.id = gr.article_id WHERE a.author_id = ?",
                Long.class, AUTHOR_ID));
    }

    @Test
    void batchesMultiPackageAndMultiLinkWritesAndThrowsConflictOnMissingIds() {
        create(ArticleStatus.DRAFT, List.of(
                release(null, "1.0", 0,
                        List.of(pkg(null, 0, 0, "本体"), pkg(null, 1, 1, "补丁")),
                        List.of(link(null, 0), link(null, 1))),
                release(null, "1.1", 1,
                        List.of(),
                        List.of(link(null, 0)))
        ));
        GameContent before = game();
        long release10 = before.releases().get(0).id();
        long release11 = before.releases().get(1).id();
        long pkgMain = before.releases().get(0).packages().get(0).id();
        long pkgPatch = before.releases().get(0).packages().get(1).id();
        long link10a = before.releases().get(0).links().get(0).id();
        long link10b = before.releases().get(0).links().get(1).id();
        long link11a = before.releases().get(1).links().get(0).id();

        AtomicInteger pkgInsertBatches = new AtomicInteger();
        AtomicInteger pkgUpdateBatches = new AtomicInteger();
        AtomicInteger linkInsertBatches = new AtomicInteger();
        AtomicInteger linkUpdateBatches = new AtomicInteger();
        NamedParameterJdbcTemplate countingJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("INSERT INTO content.game_package")) pkgInsertBatches.incrementAndGet();
                if (sql.contains("UPDATE content.game_package")) pkgUpdateBatches.incrementAndGet();
                if (sql.contains("INSERT INTO content.game_download_link")) linkInsertBatches.incrementAndGet();
                if (sql.contains("UPDATE content.game_download_link")) linkUpdateBatches.incrementAndGet();
                return super.batchUpdate(sql, batchArgs);
            }
        };
        new JdbcGameContentWriter(countingJdbc).replaceReleases(articleId, List.of(
                release(release10, "1.0", 0,
                        List.of(pkg(pkgPatch, 1, 0, "补丁置顶"), pkg(null, 2, 1, "DLC新包")),
                        List.of(link(link10b, 0), link(null, 1))),
                release(release11, "1.1", 1,
                        List.of(pkg(pkgMain, 0, 0, "迁移本体")),
                        List.of(link(link11a, 0), link(link10a, 1)))
        ));
        assertEquals(1, pkgInsertBatches.get());
        assertEquals(1, pkgUpdateBatches.get());
        assertEquals(1, linkInsertBatches.get());
        assertEquals(1, linkUpdateBatches.get());

        GameContent after = game();
        assertEquals(List.of("补丁置顶", "DLC新包"),
                after.releases().get(0).packages().stream().map(GameContent.GamePackage::label).toList());
        assertEquals(List.of("迁移本体"),
                after.releases().get(1).packages().stream().map(GameContent.GamePackage::label).toList());
        assertEquals(List.of(link11a, link10a),
                after.releases().get(1).links().stream().map(GameContent.GameDownloadLink::id).toList());

        NamedParameterJdbcTemplate missingPkgJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("UPDATE content.game_package")) {
                    jdbc.update("DELETE FROM content.game_package WHERE id = ?", pkgMain);
                }
                return super.batchUpdate(sql, batchArgs);
            }
        };
        BusinessException pkgConflict = assertThrows(BusinessException.class, () ->
                new JdbcGameContentWriter(missingPkgJdbc).replaceReleases(articleId, List.of(
                        release(release10, "1.0", 0, List.of(pkg(pkgPatch, 1, 0, "补丁置顶")), List.of(link(link10b, 0))),
                        release(release11, "1.1", 1, List.of(pkg(pkgMain, 0, 0, "并发删除")), List.of(link(link11a, 0)))
                )));
        assertEquals(409, pkgConflict.getStatus());

        NamedParameterJdbcTemplate missingLinkJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("UPDATE content.game_download_link")) {
                    jdbc.update("DELETE FROM content.game_download_link WHERE id = ?", link11a);
                }
                return super.batchUpdate(sql, batchArgs);
            }
        };
        BusinessException linkConflict = assertThrows(BusinessException.class, () ->
                new JdbcGameContentWriter(missingLinkJdbc).replaceReleases(articleId, List.of(
                        release(release10, "1.0", 0, List.of(pkg(pkgPatch, 1, 0, "补丁置顶")), List.of(link(link10b, 0))),
                        release(release11, "1.1", 1, List.of(), List.of(link(link11a, 0)))
                )));
        assertEquals(409, linkConflict.getStatus());
    }

    @Test
    void revealsLinksOnlyToReadersWhoCanReadTheGameOrToItsAuthor() {
        create(ArticleStatus.DRAFT, List.of(release(null, "1.0", 0, List.of(), List.of(link(null, 0)))));
        long linkId = game().releases().getFirst().links().getFirst().id();

        assertTrue(links.findRevealable(linkId, READER_ID, ContentRating.ADULT).isEmpty());
        assertEquals(BAIDU, links.findRevealable(linkId, AUTHOR_ID, ContentRating.GENERAL).orElseThrow().url());

        jdbc.update("UPDATE content.article SET status = 'PUBLISHED', published_at = now(), content_rating = 'TEEN' WHERE id = ?", articleId);
        assertTrue(links.findRevealable(linkId, READER_ID, ContentRating.GENERAL).isEmpty());
        GameDownloadLinkReader.LinkSecret secret = links.findRevealable(linkId, READER_ID, ContentRating.TEEN).orElseThrow();
        assertEquals("x1y2", secret.extractionCode());
        assertEquals(articleId, secret.articleId());
    }

    @Test
    void approvalAcceptsEitherAReadyFileOrADownloadLink() {
        create(ArticleStatus.DRAFT, List.of(release(null, "1.0", 0, List.of(), List.of())));
        assertFalse(administration.hasPublishableMedia(articleId, ArticleType.GAME));

        long releaseId = game().releases().getFirst().id();
        update(0, List.of(release(releaseId, "1.0", 0, List.of(), List.of(link(null, 0)))));
        assertTrue(administration.hasPublishableMedia(articleId, ArticleType.GAME));

        update(1, List.of(release(releaseId, "1.0", 0, List.of(pkg(null, 0, 0, null)), List.of())));
        assertTrue(administration.hasPublishableMedia(articleId, ArticleType.GAME));
        jdbc.update("UPDATE content.media_asset SET status = 'FAILED' WHERE id = ?", PACKAGE_ASSETS.getFirst());
        assertFalse(administration.hasPublishableMedia(articleId, ArticleType.GAME));
    }

    private void create(ArticleStatus status, List<ContentArticleWriteModel.GameReleaseWriteModel> releases) {
        requestId = UUID.randomUUID();
        articleId = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, model(status, releases)).articleId();
    }

    private void update(long expectedVersion, List<ContentArticleWriteModel.GameReleaseWriteModel> releases) {
        updates.update(articleId, AUTHOR_ID, expectedVersion, model(ArticleStatus.DRAFT, releases));
    }

    private GameContent game() {
        return (GameContent) reader.findById(articleId).orElseThrow().content();
    }

    private ContentArticleWriteModel model(ArticleStatus status, List<ContentArticleWriteModel.GameReleaseWriteModel> releases) {
        return new ContentArticleWriteModel(
                ArticleType.GAME, status, ArticleVisibility.PUBLIC, "游戏投稿", null,
                "<p>介绍</p>", List.of(), null, ContentRating.GENERAL, null, List.of(), List.of(),
                new ContentArticleWriteModel.GameWriteModel("Studio", "Ren'Py", LocalDate.of(2023, 10, 29), releases)
        );
    }

    private ContentArticleWriteModel.GameReleaseWriteModel release(
            Long id, String versionName, int position,
            List<ContentArticleWriteModel.GamePackageWriteModel> packages,
            List<ContentArticleWriteModel.GameDownloadLinkWriteModel> downloadLinks
    ) {
        return new ContentArticleWriteModel.GameReleaseWriteModel(
                id, versionName, null, null, position, packages, downloadLinks);
    }

    private ContentArticleWriteModel.GamePackageWriteModel pkg(Long id, int asset, int position, String label) {
        return new ContentArticleWriteModel.GamePackageWriteModel(
                id, PACKAGE_ASSETS.get(asset), label, GamePlatform.WINDOWS, GameArchitecture.X64, position);
    }

    private ContentArticleWriteModel.GameDownloadLinkWriteModel link(Long id, int position) {
        return new ContentArticleWriteModel.GameDownloadLinkWriteModel(id, "百度网盘", BAIDU, "x1y2", GamePlatform.WINDOWS, position);
    }

    private void seed() {
        for (long user : new long[]{AUTHOR_ID, READER_ID}) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, user, "game-user-" + user);
        }
        for (int index = 0; index < PACKAGE_ASSETS.size(); index++) {
            jdbc.update("""
                    INSERT INTO content.media_asset
                        (id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                         media_kind, mime_type, byte_size, sha256, status)
                    VALUES (?, ?, 's3', 'content', ?, ?, 'ARCHIVE', 'application/zip', 100, ?, 'READY')
                    """, PACKAGE_ASSETS.get(index), AUTHOR_ID, "game/" + index + ".zip", index + ".zip",
                    Integer.toHexString(index + 10).repeat(64).substring(0, 64));
        }
    }

    private void cleanup() {
        if (requestId != null) jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", requestId);
        if (articleId != null) jdbc.update("DELETE FROM content.article WHERE id = ?", articleId);
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?, ?)", PACKAGE_ASSETS.toArray());
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, READER_ID);
    }
}
