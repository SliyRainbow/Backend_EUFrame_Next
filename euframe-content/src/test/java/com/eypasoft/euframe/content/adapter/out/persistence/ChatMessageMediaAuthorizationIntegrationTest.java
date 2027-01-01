package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.port.in.AuthorizeMediaAssetUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.application.query.MediaAssetAccessService;
import com.eypasoft.euframe.content.application.query.MediaAssetAuthorizationService;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 在真实 PostgreSQL 上验证私信私有图片附件的读取鉴权、在用保护与撤回失效：
 * 未撤回时仅发送方与接收方可读（RESTRICTED），第三方与游客一律拒绝，且受软删除守卫保护；
 * 撤回清空 media_asset_id 后接收方与第三方均不可读，且资产不再处于在用状态。
 */
class ChatMessageMediaAuthorizationIntegrationTest {

    private static final long SENDER_ID = 9_868_001L;
    private static final long RECEIVER_ID = 9_868_002L;
    private static final long OUTSIDER_ID = 9_868_003L;
    private static final long DM_IMAGE_ASSET_ID = 9_869_001L;

    private JdbcTemplate jdbc;
    private MediaAssetAuthorizationService authorization;
    private long messageId;

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);

        JdbcMediaAssetReader assetReader = new JdbcMediaAssetReader(namedJdbc, JsonMapper.builder().build());
        JdbcMediaAssetVisibilityReader visibilityReader = new JdbcMediaAssetVisibilityReader(namedJdbc);
        JdbcContentDownloadReader downloadReader = new JdbcContentDownloadReader(namedJdbc);
        ContentAccessPolicy accessPolicy = mock(ContentAccessPolicy.class);
        ContentBodyAccessService bodyAccess = mock(ContentBodyAccessService.class);
        MediaAssetAccessService assetAccess = new MediaAssetAccessService(
                visibilityReader, new JsoupContentBodyPolicy(), bodyAccess, downloadReader, accessPolicy);
        GetViewerContentRatingUseCase ratings = mock(GetViewerContentRatingUseCase.class);
        when(ratings.viewerRating(any())).thenReturn(ContentRating.GENERAL);
        authorization = new MediaAssetAuthorizationService(assetReader, assetAccess, ratings);

        cleanUp();
        for (long userId : List.of(SENDER_ID, RECEIVER_ID, OUTSIDER_ID)) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, password, role, status, created_at, updated_at, username,
                                                       version, token_version)
                    VALUES (?, 'x', 'USER', 1, now(), now(), ?, 0, 1)
                    """, userId, "dm_media_probe_" + userId);
        }
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_location_code, bucket_name, storage_key,
                                                 original_filename, media_kind, mime_type, byte_size, sha256,
                                                 status, metadata, publicly_readable)
                VALUES (?, ?, 'local-default', '', ?, 'dm-photo.jpg', 'IMAGE', 'image/jpeg', 65536, repeat('c', 64),
                        'READY', '{}'::jsonb, false)
                """, DM_IMAGE_ASSET_ID, SENDER_ID, "test/dm/" + DM_IMAGE_ASSET_ID + "/dm-photo.jpg");

        messageId = jdbc.queryForObject("""
                INSERT INTO message.chat_message (sender_id, receiver_id, content, type, status, media_asset_id, created_at)
                VALUES (?, ?, '', 2, 1, ?, now()) RETURNING id
                """, Long.class, SENDER_ID, RECEIVER_ID, DM_IMAGE_ASSET_ID);
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    @Test
    void onlyParticipantsCanReadActiveDmImageAndRecallRevokesReceiverAccessAndInUseGuard() {
        AuthenticatedAccount sender = account(SENDER_ID);
        AuthenticatedAccount receiver = account(RECEIVER_ID);
        AuthenticatedAccount outsider = account(OUTSIDER_ID);

        AuthorizeMediaAssetUseCase.AuthorizedAsset senderDecision =
                authorization.authorize(DM_IMAGE_ASSET_ID, false, null, sender, a -> true);
        assertThat(senderDecision).isNotNull();
        assertThat(senderDecision.exposure()).isEqualTo(MediaDeliveryPort.Exposure.RESTRICTED);

        AuthorizeMediaAssetUseCase.AuthorizedAsset receiverDecision =
                authorization.authorize(DM_IMAGE_ASSET_ID, false, null, receiver, a -> true);
        assertThat(receiverDecision).isNotNull();
        assertThat(receiverDecision.exposure()).isEqualTo(MediaDeliveryPort.Exposure.RESTRICTED);

        // 第三方与游客一律拒绝
        assertThat(authorization.authorize(DM_IMAGE_ASSET_ID, false, null, outsider, a -> true)).isNull();
        assertThat(authorization.authorize(DM_IMAGE_ASSET_ID, false, null, null, a -> true)).isNull();

        // 在用标记与软删除守卫保护未撤回的私信图片
        Boolean inUseBeforeRecall = jdbc.queryForObject(
                "SELECT " + MediaAssetUsageSql.IN_USE + " FROM content.media_asset asset WHERE asset.id = ?",
                Boolean.class, DM_IMAGE_ASSET_ID);
        assertThat(inUseBeforeRecall).isTrue();
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE content.media_asset SET status = 'DELETED' WHERE id = ?", DM_IMAGE_ASSET_ID))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 撤回后：接收方与第三方均不可再读取，且资产不再被占用、允许软删除
        jdbc.update("""
                UPDATE message.chat_message
                SET content = '', media_asset_id = NULL, recalled_at = now()
                WHERE id = ?
                """, messageId);

        assertThat(authorization.authorize(DM_IMAGE_ASSET_ID, false, null, receiver, a -> true)).isNull();
        assertThat(authorization.authorize(DM_IMAGE_ASSET_ID, false, null, outsider, a -> true)).isNull();
        Boolean inUseAfterRecall = jdbc.queryForObject(
                "SELECT " + MediaAssetUsageSql.IN_USE + " FROM content.media_asset asset WHERE asset.id = ?",
                Boolean.class, DM_IMAGE_ASSET_ID);
        assertThat(inUseAfterRecall).isFalse();
        assertThat(jdbc.update("UPDATE content.media_asset SET status = 'DELETED' WHERE id = ?", DM_IMAGE_ASSET_ID))
                .isEqualTo(1);
    }

    private void cleanUp() {
        jdbc.update("DELETE FROM message.chat_message WHERE sender_id IN (?, ?, ?) OR receiver_id IN (?, ?, ?)",
                SENDER_ID, RECEIVER_ID, OUTSIDER_ID, SENDER_ID, RECEIVER_ID, OUTSIDER_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id = ?", DM_IMAGE_ASSET_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)",
                SENDER_ID, RECEIVER_ID, OUTSIDER_ID);
    }

    private static AuthenticatedAccount account(long id) {
        AuthenticatedAccount account = mock(AuthenticatedAccount.class);
        when(account.getId()).thenReturn(id);
        when(account.getUsername()).thenReturn("dm_probe_" + id);
        when(account.getRole()).thenReturn("USER");
        when(account.getTokenVersion()).thenReturn(1L);
        return account;
    }
}
