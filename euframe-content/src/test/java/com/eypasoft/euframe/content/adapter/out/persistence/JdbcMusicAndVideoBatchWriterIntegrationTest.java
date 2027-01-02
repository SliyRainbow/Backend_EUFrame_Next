package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.LyricsFormat;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicLyricsWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicTrackWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoEpisodeWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoSubtitleWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoWriteModel;
import com.eypasoft.euframe.content.domain.model.MusicContent;
import com.eypasoft.euframe.content.domain.model.VideoContent;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcMusicAndVideoBatchWriterIntegrationTest {

    private static final long AUTHOR_ID = 9_791_001L;
    private static final long ARTICLE_BASE = 9_791_100L;
    private static final long ASSET_BASE = 9_791_200L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcContentArticleReader reader;
    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        reader = new JdbcContentArticleReader(new NamedParameterJdbcTemplate(dataSource));
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, 'batch-writer-it-user', 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR_ID);
        for (int i = 0; i < 6; i++) {
            insertAsset(ASSET_BASE + i, i < 2 ? "AUDIO" : (i < 4 ? "VIDEO" : "SUBTITLE"));
        }
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void musicInsertAndReplacePreserveIdsOrderAndDefaultLyricsSwaps() {
        long articleId = insertArticle(1, "MUSIC");
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        JdbcMusicContentWriter writer = new JdbcMusicContentWriter(namedJdbc, new JdbcContentTextAttachmentWriter(namedJdbc));

        tx.executeWithoutResult(status -> writer.insert(articleId, new MusicWriteModel(
                "Album One", "Artist One", LocalDate.of(2026, 5, 1),
                List.of(
                        new MusicTrackWriteModel("Track A", "Singer A", 1, 1, 0, ASSET_BASE, null, 180_000L, List.of(
                                new MusicLyricsWriteModel("zh-CN", LyricsFormat.PLAIN, "歌词A-1", null, 0, true),
                                new MusicLyricsWriteModel("zh-CN", LyricsFormat.LRC, "[00:01.00]歌词A-2", null, 50, false)
                        )),
                        new MusicTrackWriteModel("Track B", null, 1, 2, 1, ASSET_BASE + 1, null, null, List.of(
                                new MusicLyricsWriteModel("en-US", LyricsFormat.PLAIN, "Lyrics B", null, 0, true)
                        )),
                        new MusicTrackWriteModel("Track C", "Singer C", 1, 3, 2, ASSET_BASE, null, 210_000L, List.of())
                )
        )));

        MusicContent created = (MusicContent) reader.findById(articleId).orElseThrow().content();
        assertEquals(3, created.tracks().size());
        var trackA = created.tracks().get(0);
        var trackB = created.tracks().get(1);
        var trackC = created.tracks().get(2);
        assertEquals("Track A", trackA.title());
        assertNull(trackB.artist());
        assertNull(trackB.durationMs());
        assertEquals(2, trackA.lyrics().size());
        long lyricsA1 = trackA.lyrics().stream().filter(l -> "歌词A-1".equals(l.contentText())).findFirst().orElseThrow().id();
        long lyricsA2 = trackA.lyrics().stream().filter(l -> "[00:01.00]歌词A-2".equals(l.contentText())).findFirst().orElseThrow().id();

        // Replace: remove Track C, swap positions & track numbers of Track A and Track B, add Track D,
        // swap default lyrics on Track A, delete lyrics on Track B, add lyrics on Track D.
        tx.executeWithoutResult(status -> writer.replace(articleId, new MusicWriteModel(
                "Album Updated", "Artist Updated", LocalDate.of(2026, 6, 1),
                List.of(
                        new MusicTrackWriteModel(trackB.id(), "Track B Updated", "Singer B", 1, 1, 0,
                                ASSET_BASE + 1, null, 195_000L, List.of()),
                        new MusicTrackWriteModel(trackA.id(), "Track A Updated", "Singer A", 1, 2, 1,
                                ASSET_BASE, null, 181_000L, List.of(
                                new MusicLyricsWriteModel(lyricsA1, "zh-CN", LyricsFormat.PLAIN, "歌词A-1 修订", null, 0, false),
                                new MusicLyricsWriteModel(lyricsA2, "zh-CN", LyricsFormat.LRC, "[00:01.00]歌词A-2 默认", null, 10, true),
                                new MusicLyricsWriteModel("ja-JP", LyricsFormat.PLAIN, "歌詞A-JP", null, 0, true)
                        )),
                        new MusicTrackWriteModel("Track D New", null, 2, 1, 2, ASSET_BASE, null, 120_000L, List.of(
                                new MusicLyricsWriteModel("zh-CN", LyricsFormat.PLAIN, "歌词D", null, 0, true)
                        ))
                )
        )));

        MusicContent updated = (MusicContent) reader.findById(articleId).orElseThrow().content();
        assertEquals("Album Updated", updated.albumTitle());
        assertEquals(3, updated.tracks().size());
        assertEquals(trackB.id(), updated.tracks().get(0).id());
        assertEquals("Track B Updated", updated.tracks().get(0).title());
        assertTrue(updated.tracks().get(0).lyrics().isEmpty());

        var updatedA = updated.tracks().get(1);
        assertEquals(trackA.id(), updatedA.id());
        assertEquals(3, updatedA.lyrics().size());
        var updatedA1 = updatedA.lyrics().stream().filter(l -> l.id() == lyricsA1).findFirst().orElseThrow();
        var updatedA2 = updatedA.lyrics().stream().filter(l -> l.id() == lyricsA2).findFirst().orElseThrow();
        assertFalse(updatedA1.defaultLyrics());
        assertTrue(updatedA2.defaultLyrics());
        assertEquals("歌词A-1 修订", updatedA1.contentText());

        var addedD = updated.tracks().get(2);
        assertNotEquals(trackC.id(), addedD.id());
        assertEquals("Track D New", addedD.title());
        assertEquals(1, addedD.lyrics().size());
        assertEquals("歌词D", addedD.lyrics().getFirst().contentText());
    }

    @Test
    void videoInsertAndReplacePreserveIdsDefaultSwapsAndDeferredUniqueConstraints() {
        long articleId = insertArticle(2, "VIDEO");
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        JdbcVideoContentWriter writer = new JdbcVideoContentWriter(namedJdbc, new JdbcContentTextAttachmentWriter(namedJdbc));

        tx.executeWithoutResult(status -> writer.insert(articleId, new VideoWriteModel(List.of(
                new VideoEpisodeWriteModel("Ep 1", 0, ASSET_BASE + 2, null, 60_000L, List.of(
                        new VideoSubtitleWriteModel(ASSET_BASE + 4, "zh-CN", "简体", SubtitleFormat.VTT, true, 0),
                        new VideoSubtitleWriteModel(ASSET_BASE + 5, "zh-CN", "繁体", SubtitleFormat.SRT, false, 1)
                )),
                new VideoEpisodeWriteModel("Ep 2", 1, ASSET_BASE + 3, null, null, List.of(
                        new VideoSubtitleWriteModel(ASSET_BASE + 4, "en-US", "English", SubtitleFormat.VTT, true, 0)
                )),
                new VideoEpisodeWriteModel("Ep 3", 2, ASSET_BASE + 2, null, 90_000L, List.of())
        ))));

        VideoContent created = (VideoContent) reader.findById(articleId).orElseThrow().content();
        assertEquals(3, created.episodes().size());
        var ep1 = created.episodes().get(0);
        var ep2 = created.episodes().get(1);
        var ep3 = created.episodes().get(2);
        long sub1 = ep1.subtitles().get(0).id();
        long sub2 = ep1.subtitles().get(1).id();

        // Replace: swap Ep 1 and Ep 2 positions, delete Ep 3, add Ep 4,
        // swap both is_default AND assetId between sub1 and sub2 (requires DEFERRED uk_video_subtitle_language_asset).
        tx.executeWithoutResult(status -> writer.replace(articleId, new VideoWriteModel(List.of(
                new VideoEpisodeWriteModel(ep2.id(), "Ep 2 Updated", 0, ASSET_BASE + 3, null, 70_000L, List.of()),
                new VideoEpisodeWriteModel(ep1.id(), "Ep 1 Updated", 1, ASSET_BASE + 2, null, 61_000L, List.of(
                        new VideoSubtitleWriteModel(sub1, ASSET_BASE + 5, "zh-CN", "繁体-原1", SubtitleFormat.VTT, false, 0),
                        new VideoSubtitleWriteModel(sub2, ASSET_BASE + 4, "zh-CN", "简体-原2", SubtitleFormat.SRT, true, 1),
                        new VideoSubtitleWriteModel(ASSET_BASE + 4, "ja-JP", "日本語", SubtitleFormat.ASS, true, 2)
                )),
                new VideoEpisodeWriteModel("Ep 4 New", 2, ASSET_BASE + 3, null, 80_000L, List.of(
                        new VideoSubtitleWriteModel(ASSET_BASE + 5, "zh-CN", "新集字幕", SubtitleFormat.VTT, true, 0)
                ))
        ))));

        VideoContent updated = (VideoContent) reader.findById(articleId).orElseThrow().content();
        assertEquals(3, updated.episodes().size());
        assertEquals(ep2.id(), updated.episodes().get(0).id());
        assertTrue(updated.episodes().get(0).subtitles().isEmpty());

        var updatedEp1 = updated.episodes().get(1);
        assertEquals(ep1.id(), updatedEp1.id());
        assertEquals(3, updatedEp1.subtitles().size());
        var updatedSub1 = updatedEp1.subtitles().stream().filter(s -> s.id() == sub1).findFirst().orElseThrow();
        var updatedSub2 = updatedEp1.subtitles().stream().filter(s -> s.id() == sub2).findFirst().orElseThrow();
        assertEquals(ASSET_BASE + 5, updatedSub1.assetId());
        assertFalse(updatedSub1.defaultSubtitle());
        assertEquals(ASSET_BASE + 4, updatedSub2.assetId());
        assertTrue(updatedSub2.defaultSubtitle());

        var addedEp4 = updated.episodes().get(2);
        assertNotEquals(ep3.id(), addedEp4.id());
        assertEquals("Ep 4 New", addedEp4.title());
        assertEquals(1, addedEp4.subtitles().size());
    }

    @Test
    void preservesValidationErrorsForInvalidCreateAndAttachmentIds() {
        long musicArticle = insertArticle(3, "MUSIC");
        long videoArticle = insertArticle(4, "VIDEO");
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        JdbcContentTextAttachmentWriter attachments = new JdbcContentTextAttachmentWriter(namedJdbc);
        JdbcMusicContentWriter musicWriter = new JdbcMusicContentWriter(namedJdbc, attachments);
        JdbcVideoContentWriter videoWriter = new JdbcVideoContentWriter(namedJdbc, attachments);

        BusinessException musicCreateErr = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> musicWriter.insert(musicArticle, new MusicWriteModel(
                        "Bad", "Artist", null, List.of(
                        new MusicTrackWriteModel(999L, "T", null, 1, 1, 0, ASSET_BASE, null, null, List.of())
                )))));
        assertEquals("创建文章时不能指定音乐曲目 ID", musicCreateErr.getMessage());

        BusinessException videoCreateErr = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> videoWriter.insert(videoArticle, new VideoWriteModel(List.of(
                        new VideoEpisodeWriteModel(999L, "E", 0, ASSET_BASE + 2, null, null, List.of())
                )))));
        assertEquals("创建文章时不能指定视频分集 ID", videoCreateErr.getMessage());

        BusinessException newTrackLyricsIdErr = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> musicWriter.insert(musicArticle, new MusicWriteModel(
                        "Bad Lyrics", "Artist", null, List.of(
                        new MusicTrackWriteModel("T", null, 1, 1, 0, ASSET_BASE, null, null, List.of(
                                new MusicLyricsWriteModel(12345L, "zh-CN", LyricsFormat.PLAIN, "text", null, 0, true)
                        ))
                )))));
        assertEquals("提交了重复或不属于当前子项的歌词 ID", newTrackLyricsIdErr.getMessage());

        BusinessException newEpSubtitleIdErr = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> videoWriter.insert(videoArticle, new VideoWriteModel(List.of(
                        new VideoEpisodeWriteModel("E", 0, ASSET_BASE + 2, null, null, List.of(
                                new VideoSubtitleWriteModel(12345L, ASSET_BASE + 4, "zh-CN", "中文", SubtitleFormat.VTT, true, 0)
                        ))
                )))));
        assertEquals("提交了重复或不属于当前子项的字幕 ID", newEpSubtitleIdErr.getMessage());
    }

    @Test
    void throws409ConflictWhenBatchUpdateMissesARetainedTrackEpisodeOrAttachment() {
        long musicArticle = insertArticle(5, "MUSIC");
        long videoArticle = insertArticle(6, "VIDEO");
        NamedParameterJdbcTemplate baseJdbc = new NamedParameterJdbcTemplate(dataSource);
        JdbcMusicContentWriter baseMusic = new JdbcMusicContentWriter(baseJdbc, new JdbcContentTextAttachmentWriter(baseJdbc));
        JdbcVideoContentWriter baseVideo = new JdbcVideoContentWriter(baseJdbc, new JdbcContentTextAttachmentWriter(baseJdbc));

        tx.executeWithoutResult(status -> baseMusic.insert(musicArticle, new MusicWriteModel(
                "Conflict Album", "Artist", null, List.of(
                new MusicTrackWriteModel("T1", null, 1, 1, 0, ASSET_BASE, null, null, List.of(
                        new MusicLyricsWriteModel("zh-CN", LyricsFormat.PLAIN, "L1", null, 0, true)
                )),
                new MusicTrackWriteModel("T2", null, 1, 2, 1, ASSET_BASE + 1, null, null, List.of())
        ))));
        var musicTracks = ((MusicContent) reader.findById(musicArticle).orElseThrow().content()).tracks();
        long track1Id = musicTracks.get(0).id();
        long track2Id = musicTracks.get(1).id();
        long lyrics1Id = musicTracks.get(0).lyrics().getFirst().id();

        // Simulate concurrent deletion of track2 right before batchUpdate of content.music_track
        AtomicBoolean deletedTrack = new AtomicBoolean();
        NamedParameterJdbcTemplate staleTrackJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("UPDATE content.music_track") && deletedTrack.compareAndSet(false, true)) {
                    getJdbcTemplate().update("DELETE FROM content.music_track WHERE id = ?", track2Id);
                }
                return super.batchUpdate(sql, batchArgs);
            }
        };
        JdbcMusicContentWriter staleMusicWriter = new JdbcMusicContentWriter(
                staleTrackJdbc, new JdbcContentTextAttachmentWriter(staleTrackJdbc));
        BusinessException trackConflict = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> staleMusicWriter.replaceTracks(musicArticle, List.of(
                        new MusicTrackWriteModel(track1Id, "T1", null, 1, 1, 0, ASSET_BASE, null, null, List.of()),
                        new MusicTrackWriteModel(track2Id, "T2", null, 1, 2, 1, ASSET_BASE + 1, null, null, List.of())
                ))));
        assertEquals(409, trackConflict.getStatus());
        assertEquals("音乐曲目在编辑期间已发生变化", trackConflict.getMessage());

        // Simulate concurrent deletion of lyrics1 right before batchUpdate of content.music_lyrics
        AtomicBoolean deletedLyrics = new AtomicBoolean();
        NamedParameterJdbcTemplate staleLyricsJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("UPDATE content.music_lyrics") && deletedLyrics.compareAndSet(false, true)) {
                    getJdbcTemplate().update("DELETE FROM content.music_lyrics WHERE id = ?", lyrics1Id);
                }
                return super.batchUpdate(sql, batchArgs);
            }
        };
        JdbcMusicContentWriter staleLyricsWriter = new JdbcMusicContentWriter(
                staleLyricsJdbc, new JdbcContentTextAttachmentWriter(staleLyricsJdbc));
        BusinessException lyricsConflict = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> staleLyricsWriter.replaceTracks(musicArticle, List.of(
                        new MusicTrackWriteModel(track1Id, "T1", null, 1, 1, 0, ASSET_BASE, null, null, List.of(
                                new MusicLyricsWriteModel(lyrics1Id, "zh-CN", LyricsFormat.PLAIN, "L1-mod", null, 0, true)
                        )),
                        new MusicTrackWriteModel(track2Id, "T2", null, 1, 2, 1, ASSET_BASE + 1, null, null, List.of())
                ))));
        assertEquals(409, lyricsConflict.getStatus());
        assertEquals("字幕或歌词在编辑期间已发生变化", lyricsConflict.getMessage());

        // Simulate concurrent deletion of episode2 right before batchUpdate of content.video_episode
        tx.executeWithoutResult(status -> baseVideo.insert(videoArticle, new VideoWriteModel(List.of(
                new VideoEpisodeWriteModel("E1", 0, ASSET_BASE + 2, null, null, List.of()),
                new VideoEpisodeWriteModel("E2", 1, ASSET_BASE + 3, null, null, List.of())
        ))));
        var episodes = ((VideoContent) reader.findById(videoArticle).orElseThrow().content()).episodes();
        long ep1Id = episodes.get(0).id();
        long ep2Id = episodes.get(1).id();

        AtomicBoolean deletedEpisode = new AtomicBoolean();
        NamedParameterJdbcTemplate staleEpisodeJdbc = new NamedParameterJdbcTemplate(dataSource) {
            @Override
            public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
                if (sql.contains("UPDATE content.video_episode") && deletedEpisode.compareAndSet(false, true)) {
                    getJdbcTemplate().update("DELETE FROM content.video_episode WHERE id = ?", ep2Id);
                }
                return super.batchUpdate(sql, batchArgs);
            }
        };
        JdbcVideoContentWriter staleVideoWriter = new JdbcVideoContentWriter(
                staleEpisodeJdbc, new JdbcContentTextAttachmentWriter(staleEpisodeJdbc));
        BusinessException episodeConflict = assertThrows(BusinessException.class, () ->
                tx.executeWithoutResult(status -> staleVideoWriter.replace(videoArticle, new VideoWriteModel(List.of(
                        new VideoEpisodeWriteModel(ep1Id, "E1", 0, ASSET_BASE + 2, null, null, List.of()),
                        new VideoEpisodeWriteModel(ep2Id, "E2", 1, ASSET_BASE + 3, null, null, List.of())
                )))));
        assertEquals(409, episodeConflict.getStatus());
        assertEquals("视频分集在编辑期间已发生变化", episodeConflict.getMessage());
    }

    @Test
    void executesBoundedConstantSqlRoundTripsRegardlessOfTrackEpisodeAndAttachmentCount() {
        long smallMusicArticle = insertArticle(7, "MUSIC");
        long largeMusicArticle = insertArticle(8, "MUSIC");
        long smallVideoArticle = insertArticle(9, "VIDEO");
        long largeVideoArticle = insertArticle(10, "VIDEO");

        AtomicInteger sqlCount = new AtomicInteger();
        DataSource countingDs = countingDataSource(dataSource, sqlCount);
        TransactionTemplate countingTx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
        NamedParameterJdbcTemplate countingJdbc = new NamedParameterJdbcTemplate(countingDs);
        JdbcContentTextAttachmentWriter countingAttachments = new JdbcContentTextAttachmentWriter(countingJdbc);
        JdbcMusicContentWriter countingMusic = new JdbcMusicContentWriter(countingJdbc, countingAttachments);
        JdbcVideoContentWriter countingVideo = new JdbcVideoContentWriter(countingJdbc, countingAttachments);

        // Music create: 2 tracks vs 12 tracks (each with 2 lyrics)
        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingMusic.insert(smallMusicArticle, musicModel(2)));
        int smallMusicInsertSql = sqlCount.get();

        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingMusic.insert(largeMusicArticle, musicModel(12)));
        int largeMusicInsertSql = sqlCount.get();

        assertEquals(smallMusicInsertSql, largeMusicInsertSql);
        assertTrue(largeMusicInsertSql <= 7, "Expected <= 7 SQL round trips for music insert, got " + largeMusicInsertSql);

        // Music replace: updating all retained tracks + swapping default lyrics (2 vs 12 tracks)
        var smallMusicTracks = ((MusicContent) reader.findById(smallMusicArticle).orElseThrow().content()).tracks();
        var largeMusicTracks = ((MusicContent) reader.findById(largeMusicArticle).orElseThrow().content()).tracks();

        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingMusic.replace(smallMusicArticle, updatedMusicModel(smallMusicTracks)));
        int smallMusicReplaceSql = sqlCount.get();

        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingMusic.replace(largeMusicArticle, updatedMusicModel(largeMusicTracks)));
        int largeMusicReplaceSql = sqlCount.get();

        assertEquals(smallMusicReplaceSql, largeMusicReplaceSql);
        assertTrue(largeMusicReplaceSql <= 7, "Expected <= 7 SQL round trips for music replace, got " + largeMusicReplaceSql);

        // Video create: 2 episodes vs 12 episodes (each with 2 subtitles)
        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingVideo.insert(smallVideoArticle, videoModel(2)));
        int smallVideoInsertSql = sqlCount.get();

        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingVideo.insert(largeVideoArticle, videoModel(12)));
        int largeVideoInsertSql = sqlCount.get();

        assertEquals(smallVideoInsertSql, largeVideoInsertSql);
        assertTrue(largeVideoInsertSql <= 7, "Expected <= 7 SQL round trips for video insert, got " + largeVideoInsertSql);

        // Video replace: updating all retained episodes + swapping default subtitles (2 vs 12 episodes)
        var smallEpisodes = ((VideoContent) reader.findById(smallVideoArticle).orElseThrow().content()).episodes();
        var largeEpisodes = ((VideoContent) reader.findById(largeVideoArticle).orElseThrow().content()).episodes();

        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingVideo.replace(smallVideoArticle, updatedVideoModel(smallEpisodes)));
        int smallVideoReplaceSql = sqlCount.get();

        sqlCount.set(0);
        countingTx.executeWithoutResult(status -> countingVideo.replace(largeVideoArticle, updatedVideoModel(largeEpisodes)));
        int largeVideoReplaceSql = sqlCount.get();

        assertEquals(smallVideoReplaceSql, largeVideoReplaceSql);
        // Includes SET CONSTRAINTS DEFERRED + IMMEDIATE around the 6 data statements (8 total, strictly constant)
        assertTrue(largeVideoReplaceSql <= 8, "Expected <= 8 SQL round trips for video replace, got " + largeVideoReplaceSql);
    }

    private MusicWriteModel musicModel(int trackCount) {
        List<MusicTrackWriteModel> tracks = new ArrayList<>(trackCount);
        for (int i = 0; i < trackCount; i++) {
            tracks.add(new MusicTrackWriteModel(
                    "Track " + i, "Artist " + i, 1, i + 1, i, ASSET_BASE + (i % 2), null, 120_000L + i,
                    List.of(
                            new MusicLyricsWriteModel("zh-CN", LyricsFormat.PLAIN, "主歌词 " + i, null, 0, true),
                            new MusicLyricsWriteModel("zh-CN", LyricsFormat.LRC, "[00:01.00]副歌词 " + i, null, 0, false)
                    )
            ));
        }
        return new MusicWriteModel("Batch Album", "Batch Artist", LocalDate.of(2026, 7, 1), tracks);
    }

    private MusicWriteModel updatedMusicModel(List<MusicContent.MusicTrack> existing) {
        List<MusicTrackWriteModel> tracks = new ArrayList<>(existing.size());
        for (int i = 0; i < existing.size(); i++) {
            var track = existing.get(i);
            int newPos = existing.size() - 1 - i;
            var lyrics = track.lyrics();
            List<MusicLyricsWriteModel> updatedLyrics = List.of(
                    new MusicLyricsWriteModel(lyrics.get(0).id(), "zh-CN", LyricsFormat.PLAIN,
                            "主歌词更新 " + i, null, 0, false),
                    new MusicLyricsWriteModel(lyrics.get(1).id(), "zh-CN", LyricsFormat.LRC,
                            "[00:01.00]副歌词默认 " + i, null, 0, true)
            );
            tracks.add(new MusicTrackWriteModel(
                    track.id(), "Track Updated " + i, "Artist " + i, 1, newPos + 1, newPos,
                    track.audioAssetId(), null, 130_000L + i, updatedLyrics
            ));
        }
        return new MusicWriteModel("Batch Album Updated", "Batch Artist", LocalDate.of(2026, 7, 2), tracks);
    }

    private VideoWriteModel videoModel(int episodeCount) {
        List<VideoEpisodeWriteModel> episodes = new ArrayList<>(episodeCount);
        for (int i = 0; i < episodeCount; i++) {
            episodes.add(new VideoEpisodeWriteModel(
                    "Episode " + i, i, ASSET_BASE + 2 + (i % 2), null, 60_000L + i,
                    List.of(
                            new VideoSubtitleWriteModel(ASSET_BASE + 4, "zh-CN", "简体 " + i, SubtitleFormat.VTT, true, 0),
                            new VideoSubtitleWriteModel(ASSET_BASE + 5, "zh-CN", "繁体 " + i, SubtitleFormat.SRT, false, 1)
                    )
            ));
        }
        return new VideoWriteModel(episodes);
    }

    private VideoWriteModel updatedVideoModel(List<VideoContent.VideoEpisode> existing) {
        List<VideoEpisodeWriteModel> episodes = new ArrayList<>(existing.size());
        for (int i = 0; i < existing.size(); i++) {
            var ep = existing.get(i);
            int newPos = existing.size() - 1 - i;
            var subs = ep.subtitles();
            List<VideoSubtitleWriteModel> updatedSubs = List.of(
                    new VideoSubtitleWriteModel(subs.get(0).id(), ASSET_BASE + 4, "zh-CN",
                            "简体更新 " + i, SubtitleFormat.VTT, false, 0),
                    new VideoSubtitleWriteModel(subs.get(1).id(), ASSET_BASE + 5, "zh-CN",
                            "繁体默认 " + i, SubtitleFormat.SRT, true, 1)
            );
            episodes.add(new VideoEpisodeWriteModel(
                    ep.id(), "Episode Updated " + i, newPos, ep.videoAssetId(), null, 65_000L + i, updatedSubs
            ));
        }
        return new VideoWriteModel(episodes);
    }

    private long insertArticle(int seq, String type) {
        long id = ARTICLE_BASE + seq;
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, ?, 'PUBLISHED', 'PUBLIC', ?, '<p>Body</p>', CURRENT_TIMESTAMP)
                """, id, AUTHOR_ID, type, "Batch Writer Article " + seq);
        return id;
    }

    private void insertAsset(long id, String kind) {
        String mime = switch (kind) {
            case "AUDIO" -> "audio/mpeg";
            case "VIDEO" -> "video/mp4";
            default -> "text/vtt";
        };
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, mime_type, byte_size, sha256, status
                ) VALUES (?, ?, 's3', 'content', ?, ?, ?, ?, 128, ?, 'READY')
                """, id, AUTHOR_ID, "batch-writer-it/" + id, "asset-" + id, kind, mime, String.format("%064x", id));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id >= ? AND id < ?", ARTICLE_BASE, ARTICLE_BASE + 100);
        jdbc.update("DELETE FROM content.media_asset WHERE id >= ? AND id < ?", ASSET_BASE, ASSET_BASE + 100);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR_ID);
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = invokeUnwrapping(delegate, method, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return countingConnection(conn, counter);
                    }
                    return result;
                }
        );
    }

    private static Connection countingConnection(Connection delegate, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = invokeUnwrapping(delegate, method, args);
                    if (result instanceof PreparedStatement ps) {
                        return countingStatement(ps, PreparedStatement.class, counter);
                    }
                    if (result instanceof Statement st) {
                        return countingStatement(st, Statement.class, counter);
                    }
                    return result;
                }
        );
    }

    private static <T extends Statement> T countingStatement(T delegate, Class<T> iface, AtomicInteger counter) {
        return iface.cast(Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("execute".equals(name) || "executeQuery".equals(name)
                            || "executeUpdate".equals(name) || "executeBatch".equals(name)) {
                        counter.incrementAndGet();
                    }
                    return invokeUnwrapping(delegate, method, args);
                }
        ));
    }

    private static Object invokeUnwrapping(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getTargetException();
        }
    }
}
