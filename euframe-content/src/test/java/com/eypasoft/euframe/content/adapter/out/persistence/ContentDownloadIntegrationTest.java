package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.application.query.MediaAssetAccessService;
import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContentDownloadIntegrationTest {
    private static final long AUTHOR = 9_877_001, ARTICLE = 9_877_101, ASSET = 9_877_201, ATTACHMENT = 9_877_202;
    private final ArticleParticipationPort comments = mock(ArticleParticipationPort.class);
    private final ViewerAccessPassPort passes = mock(ViewerAccessPassPort.class);
    private JdbcTemplate jdbc;
    private JdbcArticleDownloadWriter writer;
    private JdbcContentDownloadReader reader;
    private MediaAssetAccessService access;

    @BeforeEach
    void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        writer = new JdbcArticleDownloadWriter(named);
        reader = new JdbcContentDownloadReader(named);
        var bodies = new JsoupContentBodyPolicy();
        access = new MediaAssetAccessService(new JdbcMediaAssetVisibilityReader(named), bodies,
                new ContentBodyAccessService(bodies, comments, passes), reader,
                ContentPolicyTestFixture.allowingReads());
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                VALUES (?,'download-author','test','USER',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, AUTHOR);
        for (long id : new long[]{ASSET, ATTACHMENT}) {
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,storage_key,original_filename,
                        media_kind,mime_type,byte_size,status)
                    VALUES (?,?,'s3',?,'file.mp4','VIDEO','video/mp4',100,'READY')
                    """, id, AUTHOR, "download-test/" + id);
        }
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,title,body_html,published_at)
                VALUES (?,?,'VIDEO','PUBLISHED','PUBLIC','Download test','<p>Public description</p>',CURRENT_TIMESTAMP)
                """, ARTICLE, AUTHOR);
        jdbc.update("INSERT INTO content.video_article(article_id) VALUES (?)", ARTICLE);
        jdbc.update("INSERT INTO content.video_episode(article_id,title,position,video_asset_id) VALUES (?,'Episode',0,?)", ARTICLE, ASSET);
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?,?)", ASSET, ATTACHMENT);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR);
    }

    @Test
    void playbackIsIndependentAndEveryDownloadRechecksCurrentConditions() {
        set(DownloadPolicy.DISABLED);
        assertThat(access.isReadableAt(ASSET, ContentRating.GENERAL)).isTrue();
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isFalse();
        set(DownloadPolicy.SIGNIN);
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, null, ARTICLE)).isFalse();
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isTrue();
        set(DownloadPolicy.REPLY);
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isFalse();
        when(comments.hasVisibleComment(ARTICLE, 7)).thenReturn(true);
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isTrue();
        when(comments.hasVisibleComment(ARTICLE, 7)).thenReturn(false);
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isFalse();
        set(DownloadPolicy.PASS);
        when(passes.activePassRating(7)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isTrue();
        when(passes.activePassRating(7)).thenReturn(Optional.empty());
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L, ARTICLE)).isFalse();
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, AUTHOR, ARTICLE + 1)).isFalse();
    }

    @Test
    void attachmentRegistrationPreventsDeletionAndNeverGrantsAnInlineBypass() {
        writer.write(ARTICLE, new ContentDownloadSettings(List.of(
                new ContentDownloadSettings.Resource(ATTACHMENT, DownloadPolicy.PASS)), DownloadPolicy.ALLOW));
        assertThat(access.isReadableBy(ATTACHMENT, ContentRating.GENERAL, 7L)).isFalse();
        when(passes.activePassRating(7)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(access.isReadableBy(ATTACHMENT, ContentRating.GENERAL, 7L)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE source_kind='ARTICLE_DOWNLOAD' AND asset_id=?",
                Integer.class, ATTACHMENT)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM content.media_asset WHERE id=?", ATTACHMENT))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        writer.write(ARTICLE, new ContentDownloadSettings(List.of(), DownloadPolicy.ALLOW));
        assertThat(access.isReadableBy(ATTACHMENT, ContentRating.GENERAL, 7L)).isFalse();
    }

    @Test
    void legacyRevisionWithoutSettingsCannotResetAnExistingRestriction() {
        set(DownloadPolicy.PASS);
        writer.write(ARTICLE, null);
        assertThat(reader.settings(ARTICLE).resources()).containsExactly(new ContentDownloadSettings.Resource(ASSET, DownloadPolicy.PASS));
        assertThat(access.isDownloadableBy(ASSET, ContentRating.GENERAL, 7L)).isFalse();
        jdbc.update("UPDATE content.article SET status='ARCHIVED' WHERE id=?", ARTICLE);
        assertThat(access.isDownloadableBy(ASSET, ContentRating.ADULT, AUTHOR)).isFalse();
    }

    private void set(DownloadPolicy policy) {
        writer.write(ARTICLE, new ContentDownloadSettings(List.of(new ContentDownloadSettings.Resource(ASSET, policy)), DownloadPolicy.ALLOW));
    }
}
