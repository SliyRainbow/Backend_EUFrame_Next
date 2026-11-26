package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.query.MediaAssetAccessService;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code content.article_media} 注册表（V34）及其三个消费方的集成测试。
 *
 * <p>注册表是「哪个媒体被哪篇文章以什么角色引用」的唯一权威入口，由 8 张来源表上的
 * {@code content.sync_media_*} 触发器维护。它替换掉了此前散落在四处、写法各异的同一份
 * 引用枚举（鉴权 8 路 UNION、审核清单 11 路 UNION、替换校验 8 路 OR EXISTS、
 * 替换执行 10 条盲目 UPDATE）。</p>
 *
 * <p>这种投影表的风险全在触发器：漏一个来源、少一个角色，注册表就会静静地少几行，
 * 而后果是媒体 403 或管理端清单缺项——都不会抛异常。所以本测试的核心是
 * {@link #agreesWithAFullRecomputeAcrossEveryReferenceSource()}：拿被替换掉的
 * 那份「逐表枚举」当 oracle 全量重算一遍，与注册表做双向 diff。任何触发器 bug 会立刻现形。</p>
 *
 * <p><b>新增内容类型 / 新增资产列时</b>：必须同时在 V34 那族触发器里加一个来源、
 * 在 {@link MediaSourceKind} 里加一个枚举值、并在本测试的 oracle 里加一路 UNION。
 * 少了最后一步，前两步就没有任何东西守着了。</p>
 */
class JdbcArticleMediaRegistryIntegrationTest {

    private static final long USER_ID = 9_700_099L;

    private static final long VIDEO_ARTICLE_ID = 9_700_001L;
    private static final long MUSIC_ARTICLE_ID = 9_700_002L;
    private static final long GALLERY_ARTICLE_ID = 9_700_003L;
    private static final long GAME_ARTICLE_ID = 9_700_004L;
    private static final long LITERATURE_ARTICLE_ID = 9_700_005L;
    private static final List<Long> ARTICLE_IDS = List.of(VIDEO_ARTICLE_ID, MUSIC_ARTICLE_ID,
            GALLERY_ARTICLE_ID, GAME_ARTICLE_ID, LITERATURE_ARTICLE_ID);

    /** 同时是视频文章的封面与分集海报。线上实测有 62 对这样的资产，替换时必须两处都改到。 */
    private static final long SHARED_IMAGE_ID = 9_710_001L;
    private static final long VIDEO_FILE_ID = 9_710_002L;
    private static final long SUBTITLE_FILE_ID = 9_710_003L;
    private static final long ATTACHMENT_FILE_ID = 9_710_004L;
    private static final long AUDIO_FILE_ID = 9_710_005L;
    private static final long TRACK_COVER_ID = 9_710_006L;
    private static final long LYRICS_FILE_ID = 9_710_007L;
    private static final long GALLERY_IMAGE_ID = 9_710_008L;
    private static final long GALLERY_THUMBNAIL_ID = 9_710_009L;
    private static final long GAME_PACKAGE_ID = 9_710_010L;
    private static final long LITERATURE_SOURCE_ID = 9_710_011L;
    /** 替换用的目标资产：媒体类型与 SHARED_IMAGE 一致（IMAGE），否则兼容性校验会拒绝。 */
    private static final long REPLACEMENT_IMAGE_ID = 9_710_012L;
    /** 谁都没引用的游离资产，用来验证替换校验不会放过它。 */
    private static final long UNREFERENCED_IMAGE_ID = 9_710_013L;
    private static final List<Long> ASSET_IDS = List.of(SHARED_IMAGE_ID, VIDEO_FILE_ID, SUBTITLE_FILE_ID,
            ATTACHMENT_FILE_ID, AUDIO_FILE_ID, TRACK_COVER_ID, LYRICS_FILE_ID, GALLERY_IMAGE_ID,
            GALLERY_THUMBNAIL_ID, GAME_PACKAGE_ID, LITERATURE_SOURCE_ID, REPLACEMENT_IMAGE_ID,
            UNREFERENCED_IMAGE_ID);

    private static final long EPISODE_ID = 9_720_001L;
    private static final long SUBTITLE_ID = 9_730_001L;
    private static final long TRACK_ID = 9_740_001L;
    private static final long LYRICS_ID = 9_750_001L;
    private static final long GALLERY_ROW_ID = 9_760_001L;
    private static final long GAME_PACKAGE_ROW_ID = 9_770_001L;
    private static final long VIDEO_ATTACHMENT_ROW_ID = 9_780_001L;
    private static final long LITERATURE_SOURCE_ROW_ID = 9_780_002L;

    /**
     * 被注册表取代的那份「逐表枚举」，逐字保留下来当作 oracle。
     *
     * <p>刻意不去复用生产代码里的任何 SQL：oracle 的价值恰恰在于它是**独立的第二种算法**。
     * 如果它跟着注册表一起改，diff 就永远是 0，测试也就没意义了。</p>
     */
    private static final String ORACLE = """
            SELECT id AS article_id, cover_asset_id AS asset_id, 'COVER' AS role,
                   'ARTICLE_COVER' AS source_kind, 0::bigint AS source_id
            FROM content.article WHERE cover_asset_id IS NOT NULL
            UNION ALL SELECT article_id, asset_id, asset_role, 'ARTICLE_ASSET', id
                      FROM content.article_asset
            UNION ALL SELECT article_id, video_asset_id, 'VIDEO', 'VIDEO_EPISODE', id
                      FROM content.video_episode
            UNION ALL SELECT article_id, poster_asset_id, 'POSTER', 'VIDEO_EPISODE', id
                      FROM content.video_episode WHERE poster_asset_id IS NOT NULL
            UNION ALL SELECT e.article_id, s.asset_id, 'SUBTITLE', 'VIDEO_SUBTITLE', s.id
                      FROM content.video_subtitle s JOIN content.video_episode e ON e.id = s.episode_id
            UNION ALL SELECT article_id, audio_asset_id, 'AUDIO', 'MUSIC_TRACK', id
                      FROM content.music_track
            UNION ALL SELECT article_id, cover_asset_id, 'TRACK_COVER', 'MUSIC_TRACK', id
                      FROM content.music_track WHERE cover_asset_id IS NOT NULL
            UNION ALL SELECT t.article_id, l.source_asset_id, 'LYRICS', 'MUSIC_LYRICS', l.id
                      FROM content.music_lyrics l JOIN content.music_track t ON t.id = l.track_id
                      WHERE l.source_asset_id IS NOT NULL
            UNION ALL SELECT article_id, image_asset_id, 'GALLERY_IMAGE', 'GALLERY_IMAGE', id
                      FROM content.gallery_image
            UNION ALL SELECT article_id, thumbnail_asset_id, 'GALLERY_THUMBNAIL', 'GALLERY_IMAGE', id
                      FROM content.gallery_image WHERE thumbnail_asset_id IS NOT NULL
            UNION ALL SELECT article_id, asset_id, 'GAME_PACKAGE', 'GAME_PACKAGE', id
                      FROM content.game_package
            """;

    private JdbcTemplate jdbc;
    private MediaAssetAccessReader accessReader;
    private JdbcContentAdministrationAdapter administration;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
        accessReader = new MediaAssetAccessService(new JdbcMediaAssetVisibilityReader(named),
                new JsoupContentBodyPolicy(),
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty()), new JdbcContentDownloadReader(named),
                ContentPolicyTestFixture.allowingReads());
        administration = new JdbcContentAdministrationAdapter(named);
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    // ------------------------------------------------------------------ 注册表本身

    @Test
    void agreesWithAFullRecomputeAcrossEveryReferenceSource() {
        assertOracleAgreement("回填后");

        // 每篇文章的角色构成都要对得上，避免「两边都漏同一行」这种 diff 看不出来的情况。
        assertEquals(List.of("ATTACHMENT", "COVER", "POSTER", "SUBTITLE", "VIDEO"), rolesOf(VIDEO_ARTICLE_ID));
        assertEquals(List.of("AUDIO", "LYRICS", "TRACK_COVER"), rolesOf(MUSIC_ARTICLE_ID));
        assertEquals(List.of("GALLERY_IMAGE", "GALLERY_THUMBNAIL"), rolesOf(GALLERY_ARTICLE_ID));
        assertEquals(List.of("GAME_PACKAGE"), rolesOf(GAME_ARTICLE_ID));
        assertEquals(List.of("SOURCE"), rolesOf(LITERATURE_ARTICLE_ID));

        // 2 跳的两个来源必须落到**文章**上，而不是留着 episode_id / track_id。
        assertEquals(VIDEO_ARTICLE_ID, articleIdOf(SUBTITLE_FILE_ID));
        assertEquals(MUSIC_ARTICLE_ID, articleIdOf(LYRICS_FILE_ID));

        // 同一资产两个角色 → 两行，靠主键里的 role 区分。
        assertEquals(List.of("COVER", "POSTER"), rolesOfAsset(SHARED_IMAGE_ID));
    }

    /**
     * 触发器要覆盖 8 个来源 × INSERT/UPDATE/DELETE。每一步之后都跟一次 oracle 全量比对，
     * 所以任何一步漏同步都会在那一步就失败，而不是攒到最后。
     */
    @Test
    void keepsTheRegistryInSyncThroughInsertUpdateAndDelete() {
        // 1) article.cover_asset_id —— 唯一一个来源不是子表行的引用
        jdbc.update("UPDATE content.article SET cover_asset_id = ? WHERE id = ?",
                REPLACEMENT_IMAGE_ID, VIDEO_ARTICLE_ID);
        assertOracleAgreement("换封面后");
        assertEquals(List.of("COVER"), rolesOfAsset(REPLACEMENT_IMAGE_ID));
        assertEquals(List.of("POSTER"), rolesOfAsset(SHARED_IMAGE_ID));
        jdbc.update("UPDATE content.article SET cover_asset_id = NULL WHERE id = ?", VIDEO_ARTICLE_ID);
        assertOracleAgreement("清空封面后");
        assertTrue(rolesOfAsset(REPLACEMENT_IMAGE_ID).isEmpty());

        // 2) article_asset —— 插入、改指、删除
        jdbc.update("""
                INSERT INTO content.article_asset (id, article_id, asset_id, asset_role, position, caption)
                VALUES (9780003, ?, ?, 'DOWNLOAD', 1, '追加下载')
                """, VIDEO_ARTICLE_ID, REPLACEMENT_IMAGE_ID);
        assertOracleAgreement("新增附件后");
        assertEquals("追加下载", captionOf(VIDEO_ARTICLE_ID, REPLACEMENT_IMAGE_ID, "DOWNLOAD"));
        jdbc.update("UPDATE content.article_asset SET asset_id = ?, caption = '改了' WHERE id = 9780003",
                UNREFERENCED_IMAGE_ID);
        assertOracleAgreement("附件改指后");
        assertEquals("改了", captionOf(VIDEO_ARTICLE_ID, UNREFERENCED_IMAGE_ID, "DOWNLOAD"));
        jdbc.update("DELETE FROM content.article_asset WHERE id = 9780003");
        assertOracleAgreement("删附件后");

        // 3) video_episode —— 海报可空，置空后 POSTER 行要消失、VIDEO 行要留着
        jdbc.update("UPDATE content.video_episode SET poster_asset_id = NULL WHERE id = ?", EPISODE_ID);
        assertOracleAgreement("清空海报后");
        assertEquals(List.of("ATTACHMENT", "SUBTITLE", "VIDEO"), rolesOf(VIDEO_ARTICLE_ID));

        // 4) video_subtitle —— 2 跳：article_id 要从 episode 反查出来
        jdbc.update("""
                INSERT INTO content.video_subtitle
                    (id, episode_id, asset_id, language_tag, label, subtitle_format, is_default, position)
                VALUES (9730002, ?, ?, 'en-US', 'English', 'SRT', FALSE, 1)
                """, EPISODE_ID, REPLACEMENT_IMAGE_ID);
        assertOracleAgreement("新增字幕后");
        assertEquals(VIDEO_ARTICLE_ID, articleIdOf(REPLACEMENT_IMAGE_ID));
        assertEquals("English", captionOf(VIDEO_ARTICLE_ID, REPLACEMENT_IMAGE_ID, "SUBTITLE"));
        jdbc.update("DELETE FROM content.video_subtitle WHERE id = 9730002");
        assertOracleAgreement("删字幕后");

        // 5) music_track / 6) music_lyrics —— 歌词同样 2 跳
        jdbc.update("UPDATE content.music_track SET cover_asset_id = NULL WHERE id = ?", TRACK_ID);
        assertOracleAgreement("清空曲封后");
        jdbc.update("UPDATE content.music_lyrics SET source_asset_id = ?, language_tag = 'en-US' WHERE id = ?",
                REPLACEMENT_IMAGE_ID, LYRICS_ID);
        assertOracleAgreement("歌词改指后");
        assertEquals("en-US", captionOf(MUSIC_ARTICLE_ID, REPLACEMENT_IMAGE_ID, "LYRICS"));
        // 歌词文件可以整个撤掉（content_text 兜底），此时注册表里不该留下 LYRICS 行
        jdbc.update("UPDATE content.music_lyrics SET source_asset_id = NULL WHERE id = ?", LYRICS_ID);
        assertOracleAgreement("撤掉歌词文件后");
        assertEquals(List.of("AUDIO"), rolesOf(MUSIC_ARTICLE_ID));

        // 7) gallery_image / 8) game_package
        jdbc.update("UPDATE content.gallery_image SET thumbnail_asset_id = NULL, title = '改名' WHERE id = ?",
                GALLERY_ROW_ID);
        assertOracleAgreement("清空缩略图后");
        assertEquals("改名", captionOf(GALLERY_ARTICLE_ID, GALLERY_IMAGE_ID, "GALLERY_IMAGE"));
        jdbc.update("DELETE FROM content.game_package WHERE id = ?", GAME_PACKAGE_ROW_ID);
        assertOracleAgreement("删游戏包后");
        assertTrue(rolesOf(GAME_ARTICLE_ID).isEmpty());

        // 9) 级联：删分集要同时带走它的 VIDEO 行**和**字幕的 SUBTITLE 行
        //    （字幕行本身是被 fk_video_subtitle_episode 的 CASCADE 删掉的，
        //     那次删除又触发了字幕自己的同步触发器）
        jdbc.update("DELETE FROM content.video_episode WHERE id = ?", EPISODE_ID);
        assertOracleAgreement("级联删分集后");
        assertEquals(List.of("ATTACHMENT"), rolesOf(VIDEO_ARTICLE_ID));

        // 10) 删文章：注册表由外键 CASCADE 清空，不依赖触发器
        jdbc.update("DELETE FROM content.article WHERE id = ?", VIDEO_ARTICLE_ID);
        assertOracleAgreement("删文章后");
        assertTrue(rolesOf(VIDEO_ARTICLE_ID).isEmpty());
    }

    /**
     * 注册表是投影，不该自带一套来源表没有的删除策略。
     *
     * <p>各来源列的策略本来是有区别的：正片/附件/原图是 {@code RESTRICT}，
     * 海报/曲封/缩略图是 {@code SET NULL}。注册表的资产外键最初写成了 {@code RESTRICT}，
     * 结果「删一个只当过海报的资产」这件 V34 之前能做的事被挡下了——这条测试就是钉住那次修正。</p>
     */
    @Test
    void leavesAssetDeletionPolicyToTheSourceTables() {
        // 海报是可选装饰：删掉资产 → 海报列置空、注册表那行随之消失
        jdbc.update("UPDATE content.video_episode SET poster_asset_id = ? WHERE id = ?",
                UNREFERENCED_IMAGE_ID, EPISODE_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id = ?", UNREFERENCED_IMAGE_ID);
        assertOracleAgreement("删掉仅作海报的资产后");
        assertNull(jdbc.queryForObject("SELECT poster_asset_id FROM content.video_episode WHERE id = ?",
                Long.class, EPISODE_ID));

        // 正片不能凭空消失：仍必须被来源表自己的 RESTRICT 挡住
        var refused = org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("DELETE FROM content.media_asset WHERE id = ?", VIDEO_FILE_ID));
        assertTrue(refused.getMessage().contains("fk_video_episode_video_asset"),
                () -> "应当由来源表的外键报错，而不是注册表：" + refused.getMessage());
    }

    // ------------------------------------------------------------------ 消费方

    /** 鉴权：只看注册表 + 文章状态，不再逐表 UNION。 */
    @Test
    void resolvesMediaReadabilityFromArticleStateAlone() {
        assertTrue(accessReader.isReadableAt(VIDEO_FILE_ID, ContentRating.ADULT));
        assertTrue(accessReader.isReadableAt(SUBTITLE_FILE_ID, ContentRating.ADULT), "2 跳来源也要能鉴权");
        assertTrue(accessReader.isReadableAt(LYRICS_FILE_ID, ContentRating.ADULT), "2 跳来源也要能鉴权");
        assertFalse(accessReader.isReadableAt(UNREFERENCED_IMAGE_ID, ContentRating.ADULT), "游离资产不可读");
        assertFalse(accessReader.isReadableAt(0L, ContentRating.ADULT));

        // 文章一撤稿，它名下的媒体立刻不可读——注册表只存引用、状态实时从 article 取，
        // 所以这里不存在「投影没跟上」的窗口。
        jdbc.update("UPDATE content.article SET status = 'DRAFT' WHERE id = ?", VIDEO_ARTICLE_ID);
        assertFalse(accessReader.isReadableAt(VIDEO_FILE_ID, ContentRating.ADULT));
        assertTrue(accessReader.isReadableAt(AUDIO_FILE_ID, ContentRating.ADULT), "别的文章不受影响");

        jdbc.update("UPDATE content.article SET status = 'PUBLISHED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                MUSIC_ARTICLE_ID);
        assertFalse(accessReader.isReadableAt(AUDIO_FILE_ID, ContentRating.ADULT), "软删除的文章不算已发布");
    }

    /**
     * 分级门禁的最后一道（V35）：媒体 URL 是可猜测的自增 id，feed/详情把文章挡掉后，
     * 字节路径必须独立地再判一次分级——否则直接拼 /media-assets/{id}/content 就能拉走正片。
     */
    @Test
    void ratingCapGatesMediaBytesIndependentlyOfListings() {
        jdbc.update("UPDATE content.article SET content_rating = 'ADULT' WHERE id = ?", VIDEO_ARTICLE_ID);

        assertFalse(accessReader.isReadableAt(VIDEO_FILE_ID, ContentRating.GENERAL),
                "GENERAL 上限拿不到 ADULT 文章的正片");
        assertFalse(accessReader.isReadableAt(SUBTITLE_FILE_ID, ContentRating.TEEN),
                "2 跳来源（字幕）同样被分级挡住");
        assertFalse(accessReader.isReadableAt(VIDEO_FILE_ID, ContentRating.MATURE),
                "MATURE 上限仍低于 ADULT");
        assertTrue(accessReader.isReadableAt(VIDEO_FILE_ID, ContentRating.ADULT),
                "达到上限即放行");
        assertTrue(accessReader.isReadableAt(AUDIO_FILE_ID, ContentRating.GENERAL),
                "别的（GENERAL）文章不受影响");
        // 上限缺失必须按最严处理，不是放行
        assertFalse(accessReader.isReadableAt(VIDEO_FILE_ID, null));
    }

    /** 管理端审核清单：封面只出现一次，2 跳来源要在列表里，顺序按 role + position。 */
    @Test
    void listsReviewMediaFromTheRegistry() {
        List<ContentAdministrationView.MediaItem> media = administration
                .findReviewRecord(VIDEO_ARTICLE_ID).orElseThrow().media();

        assertEquals(List.of("ATTACHMENT", "COVER", "POSTER", "SUBTITLE", "VIDEO"),
                media.stream().map(ContentAdministrationView.MediaItem::role).toList());
        assertEquals(1, media.stream().filter(item -> "COVER".equals(item.role())).count(),
                "封面必须只出现一次：旧写法把 article.cover_asset_id 与 article_asset 里的 COVER 残留列了两遍");

        var subtitle = media.stream().filter(item -> "SUBTITLE".equals(item.role())).findFirst().orElseThrow();
        assertEquals(SUBTITLE_FILE_ID, subtitle.id());
        assertEquals("中文", subtitle.caption(), "caption 由注册表提供，口径与旧 UNION 一致");
        assertEquals("/api/content/media-assets/" + SUBTITLE_FILE_ID + "/content", subtitle.previewUrl());
        // media_asset 的列要真的取到，而不是恰好为 null
        assertEquals("one.vtt", subtitle.originalFilename());
        assertEquals("text/vtt", subtitle.mimeType());

        // 多张图的图集按作者声明的 position 排，而不是按资产 id。
        // 先给 9760001 腾出 position 0（uk_gallery_image_position 是唯一约束），
        // 再插一张 position 更小、资产 id 更大的图——两种排法在这里结论相反。
        jdbc.update("UPDATE content.gallery_image SET position = 1 WHERE id = ?", GALLERY_ROW_ID);
        jdbc.update("""
                INSERT INTO content.gallery_image (id, article_id, image_asset_id, position, title)
                VALUES (9760002, ?, ?, 0, '第一张')
                """, GALLERY_ARTICLE_ID, REPLACEMENT_IMAGE_ID);
        List<ContentAdministrationView.MediaItem> gallery = administration
                .findReviewRecord(GALLERY_ARTICLE_ID).orElseThrow().media();
        assertEquals(List.of("第一张", "Page 1"), gallery.stream()
                .filter(item -> "GALLERY_IMAGE".equals(item.role()))
                .map(ContentAdministrationView.MediaItem::caption).toList());
    }

    /** 替换校验：旧资产必须真的被这篇文章引用着，新资产要属于作者/审核员、已就绪、媒体类型一致。 */
    @Test
    void validatesReplacementAgainstActualReferences() {
        assertTrue(administration.isCompatibleReviewReplacement(
                VIDEO_ARTICLE_ID, SHARED_IMAGE_ID, REPLACEMENT_IMAGE_ID, USER_ID));
        assertTrue(administration.isCompatibleReviewReplacement(
                VIDEO_ARTICLE_ID, SUBTITLE_FILE_ID, SUBTITLE_FILE_ID, USER_ID), "2 跳来源也要认得出");

        assertFalse(administration.isCompatibleReviewReplacement(
                VIDEO_ARTICLE_ID, UNREFERENCED_IMAGE_ID, REPLACEMENT_IMAGE_ID, USER_ID),
                "这篇文章没引用过的资产不能替换");
        assertFalse(administration.isCompatibleReviewReplacement(
                MUSIC_ARTICLE_ID, SHARED_IMAGE_ID, REPLACEMENT_IMAGE_ID, USER_ID),
                "引用关系是按文章隔离的，不能拿别的文章的资产来换");
        assertFalse(administration.isCompatibleReviewReplacement(
                VIDEO_ARTICLE_ID, SHARED_IMAGE_ID, VIDEO_FILE_ID, USER_ID),
                "不能拿一个视频换掉一张图");
    }

    /**
     * 替换执行：一次调用要改掉**全部**引用。
     *
     * <p>{@link #SHARED_IMAGE_ID} 同时是封面与分集海报，正好覆盖旧代码里
     * 「10 条盲目 UPDATE 恰好都跑到了」的那种情况——现在换成按注册表定向更新，
     * 两处都不能漏。</p>
     */
    @Test
    void replacesEveryReferenceOfASharedAsset() {
        administration.replaceReviewAsset(VIDEO_ARTICLE_ID, SHARED_IMAGE_ID, REPLACEMENT_IMAGE_ID);

        assertEquals(REPLACEMENT_IMAGE_ID, jdbc.queryForObject(
                "SELECT cover_asset_id FROM content.article WHERE id = ?", Long.class, VIDEO_ARTICLE_ID));
        assertEquals(REPLACEMENT_IMAGE_ID, jdbc.queryForObject(
                "SELECT poster_asset_id FROM content.video_episode WHERE id = ?", Long.class, EPISODE_ID));
        assertEquals(List.of("COVER", "POSTER"), rolesOfAsset(REPLACEMENT_IMAGE_ID));
        assertTrue(rolesOfAsset(SHARED_IMAGE_ID).isEmpty());
        assertOracleAgreement("替换共享资产后");
    }

    /** 每个来源都要能被定向替换——这是 MediaSourceKind 那个 switch 的运行期覆盖检查。 */
    @Test
    void replacesReferencesInEverySourceTable() {
        administration.replaceReviewAsset(VIDEO_ARTICLE_ID, VIDEO_FILE_ID, REPLACEMENT_IMAGE_ID);
        assertEquals(REPLACEMENT_IMAGE_ID, jdbc.queryForObject(
                "SELECT video_asset_id FROM content.video_episode WHERE id = ?", Long.class, EPISODE_ID));

        administration.replaceReviewAsset(VIDEO_ARTICLE_ID, SUBTITLE_FILE_ID, UNREFERENCED_IMAGE_ID);
        assertEquals(UNREFERENCED_IMAGE_ID, jdbc.queryForObject(
                "SELECT asset_id FROM content.video_subtitle WHERE id = ?", Long.class, SUBTITLE_ID));

        administration.replaceReviewAsset(VIDEO_ARTICLE_ID, ATTACHMENT_FILE_ID, SHARED_IMAGE_ID);
        assertEquals(SHARED_IMAGE_ID, jdbc.queryForObject(
                "SELECT asset_id FROM content.article_asset WHERE id = ?", Long.class, VIDEO_ATTACHMENT_ROW_ID));

        administration.replaceReviewAsset(MUSIC_ARTICLE_ID, AUDIO_FILE_ID, TRACK_COVER_ID);
        assertEquals(TRACK_COVER_ID, jdbc.queryForObject(
                "SELECT audio_asset_id FROM content.music_track WHERE id = ?", Long.class, TRACK_ID));

        administration.replaceReviewAsset(MUSIC_ARTICLE_ID, LYRICS_FILE_ID, AUDIO_FILE_ID);
        assertEquals(AUDIO_FILE_ID, jdbc.queryForObject(
                "SELECT source_asset_id FROM content.music_lyrics WHERE id = ?", Long.class, LYRICS_ID));

        administration.replaceReviewAsset(GALLERY_ARTICLE_ID, GALLERY_IMAGE_ID, GALLERY_THUMBNAIL_ID);
        assertEquals(GALLERY_THUMBNAIL_ID, jdbc.queryForObject(
                "SELECT image_asset_id FROM content.gallery_image WHERE id = ?", Long.class, GALLERY_ROW_ID));

        administration.replaceReviewAsset(GAME_ARTICLE_ID, GAME_PACKAGE_ID, REPLACEMENT_IMAGE_ID);
        assertEquals(REPLACEMENT_IMAGE_ID, jdbc.queryForObject(
                "SELECT asset_id FROM content.game_package WHERE id = ?", Long.class, GAME_PACKAGE_ROW_ID));

        // 没有任何引用时静默无操作（调用方在这之前可能刚重建过附件列表）
        administration.replaceReviewAsset(LITERATURE_ARTICLE_ID, VIDEO_FILE_ID, REPLACEMENT_IMAGE_ID);
        assertEquals(LITERATURE_SOURCE_ID, jdbc.queryForObject(
                "SELECT asset_id FROM content.article_asset WHERE id = ?", Long.class, LITERATURE_SOURCE_ROW_ID));

        assertOracleAgreement("逐来源替换后");
    }

    // ------------------------------------------------------------------ 断言辅助

    /** 拿 oracle 全量重算并双向 diff。missing 说明触发器漏同步，extra 说明注册表有该删没删的行。 */
    private void assertOracleAgreement(String step) {
        Map<String, Object> diff = jdbc.queryForMap("""
                WITH oracle AS (%s),
                registry AS (SELECT article_id, asset_id, role, source_kind, source_id FROM content.article_media)
                SELECT (SELECT count(*) FROM (SELECT * FROM oracle EXCEPT SELECT * FROM registry) d) AS missing,
                       (SELECT count(*) FROM (SELECT * FROM registry EXCEPT SELECT * FROM oracle) d) AS extra,
                       (SELECT count(*) FROM registry) AS rows
                """.formatted(ORACLE));
        assertEquals(0L, diff.get("missing"), () -> step + "：注册表缺行（触发器漏同步）");
        assertEquals(0L, diff.get("extra"), () -> step + "：注册表多行（触发器没清理干净）");
        assertNotNull(diff.get("rows"));
    }

    private List<String> rolesOf(long articleId) {
        return jdbc.queryForList(
                "SELECT role FROM content.article_media WHERE article_id = ? ORDER BY role",
                String.class, articleId);
    }

    private List<String> rolesOfAsset(long assetId) {
        return jdbc.queryForList(
                "SELECT role FROM content.article_media WHERE asset_id = ? ORDER BY role",
                String.class, assetId);
    }

    private long articleIdOf(long assetId) {
        return jdbc.queryForObject(
                "SELECT article_id FROM content.article_media WHERE asset_id = ?", Long.class, assetId);
    }

    private String captionOf(long articleId, long assetId, String role) {
        return jdbc.queryForObject("""
                SELECT caption FROM content.article_media
                WHERE article_id = ? AND asset_id = ? AND role = ?
                """, String.class, articleId, assetId, role);
    }

    // ------------------------------------------------------------------ 固定数据

    /** 五种内容类型各一篇，把 8 个来源、14 个角色里能覆盖的全部铺满。 */
    private void seed() {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status, created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER_ID, "media-registry-it-" + USER_ID);

        insertAsset(SHARED_IMAGE_ID, "covers/shared.jpg", "shared.jpg", "IMAGE", "image/jpeg");
        insertAsset(VIDEO_FILE_ID, "video/one.mp4", "one.mp4", "VIDEO", "video/mp4");
        insertAsset(SUBTITLE_FILE_ID, "subtitle/one.vtt", "one.vtt", "SUBTITLE", "text/vtt");
        insertAsset(ATTACHMENT_FILE_ID, "attach/notes.zip", "notes.zip", "ARCHIVE", "application/zip");
        insertAsset(AUDIO_FILE_ID, "music/one.flac", "one.flac", "AUDIO", "audio/flac");
        insertAsset(TRACK_COVER_ID, "covers/track.jpg", "track.jpg", "IMAGE", "image/jpeg");
        insertAsset(LYRICS_FILE_ID, "lyrics/one.lrc", "one.lrc", "LYRICS", "text/plain");
        insertAsset(GALLERY_IMAGE_ID, "gallery/p1.png", "p1.png", "IMAGE", "image/png");
        insertAsset(GALLERY_THUMBNAIL_ID, "gallery/p1-thumb.png", "p1-thumb.png", "IMAGE", "image/png");
        insertAsset(GAME_PACKAGE_ID, "games/build.zip", "build.zip", "ARCHIVE", "application/zip");
        insertAsset(LITERATURE_SOURCE_ID, "docs/novel.docx", "novel.docx", "DOCUMENT",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        insertAsset(REPLACEMENT_IMAGE_ID, "covers/new.jpg", "new.jpg", "IMAGE", "image/jpeg");
        insertAsset(UNREFERENCED_IMAGE_ID, "covers/orphan.jpg", "orphan.jpg", "IMAGE", "image/jpeg");

        // VIDEO：封面 + 分集（正片 + 海报，海报复用封面那张图）+ 字幕 + 附件
        insertArticle(VIDEO_ARTICLE_ID, "VIDEO", "Video under review", SHARED_IMAGE_ID);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", VIDEO_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.video_episode (
                    id, article_id, title, position, video_asset_id, poster_asset_id, duration_ms
                ) VALUES (?, ?, 'Episode one', 0, ?, ?, 125000)
                """, EPISODE_ID, VIDEO_ARTICLE_ID, VIDEO_FILE_ID, SHARED_IMAGE_ID);
        jdbc.update("""
                INSERT INTO content.video_subtitle (
                    id, episode_id, asset_id, language_tag, label, subtitle_format, is_default, position
                ) VALUES (?, ?, ?, 'zh-CN', '中文', 'VTT', TRUE, 0)
                """, SUBTITLE_ID, EPISODE_ID, SUBTITLE_FILE_ID);
        jdbc.update("""
                INSERT INTO content.article_asset (id, article_id, asset_id, asset_role, position, caption)
                VALUES (?, ?, ?, 'ATTACHMENT', 0, '工程文件')
                """, VIDEO_ATTACHMENT_ROW_ID, VIDEO_ARTICLE_ID, ATTACHMENT_FILE_ID);

        // MUSIC：曲目（音频 + 曲封）+ 歌词文件
        insertArticle(MUSIC_ARTICLE_ID, "MUSIC", "Music under review", null);
        jdbc.update("""
                INSERT INTO content.music_article (article_id, album_title, album_artist)
                VALUES (?, 'Album', 'Album artist')
                """, MUSIC_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.music_track (
                    id, article_id, title, artist, track_number, position, audio_asset_id, cover_asset_id, duration_ms
                ) VALUES (?, ?, 'Track one', 'Artist', 1, 0, ?, ?, 185000)
                """, TRACK_ID, MUSIC_ARTICLE_ID, AUDIO_FILE_ID, TRACK_COVER_ID);
        jdbc.update("""
                INSERT INTO content.music_lyrics (
                    id, track_id, language_tag, lyrics_format, content_text, source_asset_id, is_default
                ) VALUES (?, ?, 'zh-CN', 'LRC', '兜底文本', ?, TRUE)
                """, LYRICS_ID, TRACK_ID, LYRICS_FILE_ID);

        // GALLERY：原图 + 缩略图
        insertArticle(GALLERY_ARTICLE_ID, "GALLERY", "Gallery under review", null);
        jdbc.update("INSERT INTO content.gallery_article (article_id, layout_style) VALUES (?, 'GRID')",
                GALLERY_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.gallery_image (id, article_id, image_asset_id, thumbnail_asset_id, position, title)
                VALUES (?, ?, ?, ?, 0, 'Page 1')
                """, GALLERY_ROW_ID, GALLERY_ARTICLE_ID, GALLERY_IMAGE_ID, GALLERY_THUMBNAIL_ID);

        // GAME：安装包
        insertArticle(GAME_ARTICLE_ID, "GAME", "Game under review", null);
        jdbc.update("INSERT INTO content.game_article (article_id, developer, engine) VALUES (?, 'Studio', 'Ren''Py')",
                GAME_ARTICLE_ID);
        Long releaseId = jdbc.queryForObject(
                "INSERT INTO content.game_release (article_id, version_name, position) VALUES (?, '1.0.0', 0) RETURNING id",
                Long.class, GAME_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.game_package (
                    id, article_id, release_id, asset_id, platform, architecture, position
                ) VALUES (?, ?, ?, ?, 'WINDOWS', 'ANY', 0)
                """, GAME_PACKAGE_ROW_ID, GAME_ARTICLE_ID, releaseId, GAME_PACKAGE_ID);

        // LITERATURE：没有类型化子表，媒体只能挂在 article_asset 上
        insertArticle(LITERATURE_ARTICLE_ID, "LITERATURE", "Literature under review", null);
        jdbc.update("""
                INSERT INTO content.literature_article (article_id, word_count, reading_minutes)
                VALUES (?, 4200, 21)
                """, LITERATURE_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.article_asset (id, article_id, asset_id, asset_role, position, caption)
                VALUES (?, ?, ?, 'SOURCE', 0, '原稿')
                """, LITERATURE_SOURCE_ROW_ID, LITERATURE_ARTICLE_ID, LITERATURE_SOURCE_ID);
    }

    private void insertArticle(long id, String type, String title, Long coverAssetId) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html,
                    cover_asset_id, published_at
                ) VALUES (?, ?, ?, 'PUBLISHED', 'PUBLIC', ?, 'Summary', '<p>Body</p>', ?, '2026-07-18T00:00:00Z')
                """, id, USER_ID, type, title, coverAssetId);
    }

    private void insertAsset(long id, String key, String filename, String kind, String mime) {
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, mime_type, byte_size, sha256, status
                ) VALUES (?, ?, 'local', '', ?, ?, ?, ?, 100, ?, 'READY')
                """, id, USER_ID, key, filename, kind, mime,
                Long.toHexString(id).repeat(64).substring(0, 64));
    }

    private void cleanup() {
        if (jdbc == null) return;
        // 先删子行再删文章：注册表靠外键级联，但 media_asset 的 RESTRICT 要求引用先消失
        jdbc.update("DELETE FROM content.video_subtitle WHERE id IN (9730001, 9730002)");
        jdbc.update("DELETE FROM content.article_asset WHERE id IN (9780001, 9780002, 9780003)");
        jdbc.update("DELETE FROM content.gallery_image WHERE id IN (9760001, 9760002)");
        ARTICLE_IDS.forEach(id -> jdbc.update("DELETE FROM content.article WHERE id = ?", id));
        ASSET_IDS.forEach(id -> jdbc.update("DELETE FROM content.media_asset WHERE id = ?", id));
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
