package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcUpdateContentArticleAdapter;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicLyricsWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicTrackWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.MusicWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.TypedContentWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoEpisodeWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoSubtitleWriteModel;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel.VideoWriteModel;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

/** Release regressions: actual PostgreSQL 17, seeded V48 upgrades, real aggregate writes. */
class ContentCreditMigrationTest {
    private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(PostgresTestImage.NAME);
    private static final AtomicInteger DATABASE_NUMBER = new AtomicInteger();
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private JdbcUpdateContentArticleAdapter adapter;

    @BeforeAll static void start() { DATABASE.start(); }
    @AfterAll static void stop() { DATABASE.stop(); }

    @BeforeEach void seedV48() {
        String name = "credit_case_" + DATABASE_NUMBER.incrementAndGet();
        var admin = new JdbcTemplate(new DriverManagerDataSource(
                DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        admin.execute("CREATE DATABASE " + name);
        source = new DriverManagerDataSource("jdbc:postgresql://" + DATABASE.getHost() + ":"
                + DATABASE.getMappedPort(5432) + "/" + name, DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).target("48").load().migrate();
        jdbc = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        adapter = new JdbcUpdateContentArticleAdapter(new NamedParameterJdbcTemplate(source));
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                VALUES(9840710,'credit-review','x','USER',1,now(),now(),0,0)
                """);
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,title,body_html)
                VALUES(9840711,9840710,'MUSIC','DRAFT','PRIVATE','One',''),
                      (9840712,9840710,'MUSIC','DRAFT','PRIVATE','Two',''),
                      (9840720,9840710,'VIDEO','DRAFT','PRIVATE','Video',''),
                      (9840730,9840710,'GAME','DRAFT','PRIVATE','Game','')
                """);
        jdbc.update("INSERT INTO content.music_article(article_id,album_artist) VALUES(9840711,?),(9840712,?)",
                " Echo \t", "ECHO");
        jdbc.update("INSERT INTO content.game_article(article_id,developer) VALUES(9840730,'Team A / Team B')");
        jdbc.update("INSERT INTO content.video_article(article_id) VALUES(9840720)");
        jdbc.update("""
                INSERT INTO content.media_asset(id,owner_id,storage_provider,storage_key,media_kind,mime_type,byte_size,sha256,status)
                VALUES(9840713,9840710,'local','probe.mp3','AUDIO','audio/mpeg',12,repeat('a',64),'READY'),
                      (9840721,9840710,'local','probe.mp4','VIDEO','video/mp4',12,repeat('b',64),'READY'),
                      (9840722,9840710,'local','probe.vtt','SUBTITLE','text/vtt',12,repeat('c',64),'READY'),
                      (9840728,9840710,'local','alternate.vtt','SUBTITLE','text/vtt',12,repeat('d',64),'READY')
                """);
        jdbc.update("""
                INSERT INTO content.music_track(id,article_id,title,artist,track_number,position,audio_asset_id)
                VALUES(9840714,9840711,'Track','Mixed credit',1,0,9840713),
                      (9840716,9840712,'Other track','Other credit',1,0,9840713)
                """);
        jdbc.update("""
                INSERT INTO content.music_lyrics(id,track_id,language_tag,lyrics_format,content_text,is_default)
                VALUES(9840715,9840714,'zh-CN','PLAIN','unchanged text',true),
                      (9840717,9840716,'zh-CN','PLAIN','other text',true),
                      (9840718,9840714,'zh-CN','PLAIN','second version',false)
                """);
        jdbc.update("""
                INSERT INTO content.video_episode(id,article_id,title,position,video_asset_id)
                VALUES(9840723,9840720,'Episode',0,9840721),(9840726,9840720,'Other episode',1,9840721)
                """);
        jdbc.update("""
                INSERT INTO content.video_subtitle(id,episode_id,asset_id,language_tag,subtitle_format,is_default,position)
                VALUES(9840724,9840723,9840722,'zh-CN','VTT',true,0),
                      (9840725,9840723,9840728,'zh-CN','VTT',false,1),
                      (9840727,9840726,9840722,'zh-CN','VTT',true,0)
                """);
    }

    private void migrate() { Flyway.configure().dataSource(source).load().migrate(); }

    @Test void keepsUnverifiedNameOccurrencesWithoutMergingIdentitiesOrGuessingArtistRoles() {
        migrate();
        assertThat(jdbc.queryForList("""
                SELECT credited_name FROM content.article_credit
                WHERE source_field='ALBUM_ARTIST' ORDER BY article_id
                """, String.class)).containsExactly(" Echo \t", "ECHO");
        assertThat(count("SELECT count(*) FROM content.contributor")).isZero();
        assertThat(count("SELECT count(*) FROM content.article_credit WHERE contributor_id IS NOT NULL")).isZero();
        assertThat(jdbc.queryForList("SELECT DISTINCT role FROM content.track_credit", String.class)).containsExactly("OTHER");
        assertThat(jdbc.queryForObject("""
                SELECT credited_name FROM content.article_credit WHERE source_field='GAME_DEVELOPER'
                """, String.class)).isEqualTo("Team A / Team B");
        // Two verified directory entries may have the same name; the search key follows renames.
        jdbc.update("INSERT INTO content.contributor(display_name) VALUES('Echo'),('ECHO')");
        assertThat(count("SELECT count(*) FROM content.contributor WHERE normalized_name='echo'")).isEqualTo(2);
        jdbc.update("UPDATE content.contributor SET display_name='Another name' WHERE display_name='Echo'");
        assertThat(count("SELECT count(*) FROM content.contributor WHERE normalized_name='another name'")).isEqualTo(1);
    }

    @Test void upgradesWhitespaceSourcesWithoutChangingOriginalValues() {
        jdbc.update("UPDATE content.music_article SET album_artist=? WHERE article_id=9840711", "\t\n");
        jdbc.update("UPDATE content.music_track SET artist=? WHERE id=9840714", "\r\n \t");
        jdbc.update("UPDATE content.game_article SET developer=? WHERE article_id=9840730", "\t");
        migrate();
        assertThat(count("SELECT count(*) FROM content.article_credit")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM content.track_credit")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT album_artist FROM content.music_article WHERE article_id=9840711", String.class))
                .isEqualTo("\t\n");
        assertThat(count("SELECT count(*) FROM flyway_schema_history WHERE version='49' AND success")).isEqualTo(1);
    }

    @Test void keepsLegacyProjectionCurrentAndRollsItBackWithTheSourceWhilePreservingManualCredits() {
        migrate();
        jdbc.update("""
                INSERT INTO content.article_credit(article_id,credited_name,role)
                VALUES(9840711,'Composer A','COMPOSER')
                """);
        jdbc.update("UPDATE content.music_article SET album_artist='Other name' WHERE article_id=9840711");
        assertThat(count("""
                SELECT count(*) FROM content.article_credit
                WHERE article_id=9840711 AND credited_name='Other name' AND source_field='ALBUM_ARTIST'
                """)).isEqualTo(1);
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE content.music_article SET album_artist='Rolled back' WHERE article_id=9840711");
            jdbc.update("UPDATE content.music_track SET artist='Rolled back' WHERE id=9840714");
            status.setRollbackOnly();
        });
        assertThat(count("SELECT count(*) FROM content.article_credit WHERE credited_name='Rolled back'")).isZero();
        assertThat(count("SELECT count(*) FROM content.track_credit WHERE credited_name='Rolled back'")).isZero();
        jdbc.update("UPDATE content.music_article SET album_artist=? WHERE article_id=9840711", "\t\n");
        assertThat(jdbc.queryForList("""
                SELECT credited_name FROM content.article_credit WHERE article_id=9840711
                """, String.class)).containsExactly("Composer A");
        jdbc.update("UPDATE content.game_article SET developer='Updated team' WHERE article_id=9840730");
        assertThat(count("SELECT count(*) FROM content.article_credit WHERE credited_name='Updated team'")).isEqualTo(1);
        jdbc.update("DELETE FROM content.game_article WHERE article_id=9840730");
        assertThat(count("SELECT count(*) FROM content.article_credit WHERE article_id=9840730")).isZero();
    }

    @Test void titleEditAndDefaultSwitchPreserveLyricIdsAndAllCoTranslatorCredits() {
        migrate();
        jdbc.update("""
                INSERT INTO content.lyrics_credit(lyrics_id,credited_name,role)
                VALUES(9840715,'Translator A','TRANSLATOR'),(9840715,'Translator B','TRANSLATOR')
                """);
        transaction.executeWithoutResult(status -> adapter.update(9840711, 9840710, 0,
                music(List.of(lyric(9840715L, false), new MusicLyricsWriteModel(
                        9840718L, "zh-CN", LyricsFormat.PLAIN, "second version", null, 0, true)))));
        assertThat(count("SELECT count(*) FROM content.lyrics_credit WHERE lyrics_id=9840715")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT is_default FROM content.music_lyrics WHERE id=9840718", Boolean.class)).isTrue();
        assertThat(jdbc.queryForList("SELECT id FROM content.music_lyrics WHERE track_id=9840714 ORDER BY id", Long.class))
                .containsExactly(9840715L, 9840718L);
        // Explicitly remove one version; only its own dependants are removed.
        transaction.executeWithoutResult(status -> adapter.update(9840711, 9840710, 1,
                music(List.of(new MusicLyricsWriteModel(9840718L, "zh-CN", LyricsFormat.PLAIN, "second version", null, 0, true)))));
        assertThat(count("SELECT count(*) FROM content.lyrics_credit")).isZero();
        assertThat(count("SELECT count(*) FROM content.music_lyrics WHERE id=9840717")).isEqualTo(1);
    }

    @Test void subtitleReorderAndDefaultSwitchPreserveIdsAndCredits() {
        migrate();
        jdbc.update("INSERT INTO content.subtitle_credit(subtitle_id,credited_name,role) VALUES(9840724,'Team','SUBTITLER')");
        transaction.executeWithoutResult(status -> adapter.update(9840720, 9840710, 0,
                video(List.of(subtitle(9840725L, 0, true), subtitle(9840724L, 1, false)))));
        assertThat(count("SELECT count(*) FROM content.subtitle_credit WHERE subtitle_id=9840724")).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT id FROM content.video_subtitle WHERE episode_id=9840723 ORDER BY position
                """, Long.class)).containsExactly(9840725L, 9840724L);
        assertThat(jdbc.queryForObject("SELECT is_default FROM content.video_subtitle WHERE id=9840725", Boolean.class)).isTrue();
    }

    @Test void rejectsLyricsBelongingToAnotherTrackAndRollsBackArticleAndCreditChanges() {
        migrate();
        assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                adapter.update(9840711, 9840710, 0, music(List.of(lyric(9840717L, true))))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不属于");
        assertThat(count("SELECT version FROM content.article WHERE id=9840711")).isZero();
        assertThat(count("SELECT count(*) FROM content.music_lyrics")).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT album_artist FROM content.music_article WHERE article_id=9840711", String.class))
                .isEqualTo(" Echo \t");
    }

    @Test void exchangesSubtitleSourceKeysWithinOneTransactionWithoutRecreatingTheirIds() {
        migrate();
        jdbc.update("INSERT INTO content.subtitle_credit(subtitle_id,credited_name,role) VALUES(9840724,'Team','SUBTITLER')");
        transaction.executeWithoutResult(status -> adapter.update(9840720, 9840710, 0,
                video(List.of(
                        new VideoSubtitleWriteModel(9840724L, 9840728, "zh-CN", "A", SubtitleFormat.VTT, true, 0),
                        new VideoSubtitleWriteModel(9840725L, 9840722, "zh-CN", "B", SubtitleFormat.VTT, false, 1)))));
        assertThat(count("SELECT count(*) FROM content.subtitle_credit WHERE subtitle_id=9840724")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT asset_id FROM content.video_subtitle WHERE id=9840724", Long.class)).isEqualTo(9840728);
        assertThat(jdbc.queryForObject("SELECT asset_id FROM content.video_subtitle WHERE id=9840725", Long.class)).isEqualTo(9840722);
    }

    @Test void rejectsDuplicateAndForeignSubtitleIdsWithoutRemovingExistingSubtitles() {
        migrate();
        for (var children : List.of(
                List.of(subtitle(9840727L, 0, false)),
                List.of(subtitle(9840724L, 0, true), subtitle(9840724L, 1, false)))) {
            assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                    adapter.update(9840720, 9840710, 0, video(children))))
                    .isInstanceOf(BusinessException.class);
        }
        assertThat(count("SELECT version FROM content.article WHERE id=9840720")).isZero();
        assertThat(count("SELECT count(*) FROM content.video_subtitle")).isEqualTo(3);
    }

    private int count(String sql) { return jdbc.queryForObject(sql, Integer.class); }

    private MusicLyricsWriteModel lyric(Long id, boolean defaultLyrics) {
        return new MusicLyricsWriteModel(id, "zh-CN", LyricsFormat.PLAIN, "unchanged text", null, 0, defaultLyrics);
    }

    private VideoSubtitleWriteModel subtitle(Long id, int position, boolean defaultSubtitle) {
        long assetId = Long.valueOf(9840725).equals(id) ? 9840728 : 9840722;
        return new VideoSubtitleWriteModel(id, assetId, "zh-CN", "Chinese", SubtitleFormat.VTT, defaultSubtitle, position);
    }

    private ContentArticleWriteModel music(List<MusicLyricsWriteModel> lyrics) {
        return model(ArticleType.MUSIC, new MusicWriteModel(null, "Other Artist", null, List.of(
                new MusicTrackWriteModel(9840714L, "Track", "Track credit", 1, 1, 0, 9840713, null, null, lyrics))));
    }

    private ContentArticleWriteModel video(List<VideoSubtitleWriteModel> subtitles) {
        return model(ArticleType.VIDEO, new VideoWriteModel(List.of(
                new VideoEpisodeWriteModel(9840723L, "Episode", 0, 9840721, null, null, false, subtitles),
                new VideoEpisodeWriteModel(9840726L, "Other", 1, 9840721, null, null, false,
                        List.of(subtitle(9840727L, 0, true))))));
    }

    private ContentArticleWriteModel model(ArticleType type, TypedContentWriteModel content) {
        return new ContentArticleWriteModel(type, ArticleStatus.DRAFT, ArticleVisibility.PRIVATE,
                null, "Title changed", null, "", List.of(), null, ContentRating.GENERAL, null, List.of(), List.of(), content);
    }
}
