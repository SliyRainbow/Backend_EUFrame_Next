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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 在真实 PostgreSQL 上验证售后事件私有凭证图片的读取鉴权：
 * 仅订单买家、订单商户店主及平台管理员可读（且暴露级别为 RESTRICTED），非参与方与游客一律拒绝。
 */
class AfterSaleEvidenceMediaAuthorizationIntegrationTest {

    private static final long BUYER_ID = 9_860_001L;
    private static final long MERCHANT_OWNER_ID = 9_860_002L;
    private static final long OUTSIDER_ID = 9_860_003L;
    private static final long ADMIN_ID = 9_860_004L;

    private static final long BUYER_EVIDENCE_ASSET_ID = 9_861_001L;
    private static final long MERCHANT_EVIDENCE_ASSET_ID = 9_861_002L;

    private static final long MERCHANT_ID = 9_863_001L;
    private static final long ORDER_ID = 9_865_001L;
    private static final long AFTER_SALE_ID = 9_866_001L;
    private static final long BUYER_EVENT_ID = 9_867_001L;
    private static final long MERCHANT_EVENT_ID = 9_867_002L;

    private JdbcTemplate jdbc;
    private MediaAssetAuthorizationService authorization;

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
        for (long userId : List.of(BUYER_ID, MERCHANT_OWNER_ID, OUTSIDER_ID, ADMIN_ID)) {
            String role = userId == ADMIN_ID ? "ADMIN" : "USER";
            jdbc.update("""
                    INSERT INTO identity.user_account (id, password, role, status, created_at, updated_at, username,
                                                       version, token_version)
                    VALUES (?, 'x', ?, 1, now(), now(), ?, 0, 1)
                    """, userId, role, "as_ev_probe_" + userId);
        }
        jdbc.update("""
                INSERT INTO commerce.merchant (id, owner_user_id, display_name, status)
                VALUES (?, ?, '凭证鉴权测试店', 'ACTIVE')
                """, MERCHANT_ID, MERCHANT_OWNER_ID);
        jdbc.update("""
                INSERT INTO commerce.shop_order (id, order_no, buyer_user_id, merchant_id, total_amount, status,
                                                 paid_at, payment_method)
                VALUES (?, '202612299865', ?, ?, 79.80, 'SHIPPED', now(), 'BALANCE')
                """, ORDER_ID, BUYER_ID, MERCHANT_ID);
        jdbc.update("""
                INSERT INTO commerce.after_sale (id, order_id, type, status, reason, resolution_note, due_at)
                VALUES (?, ?, 'RETURN_AND_REFUND', 'REJECTED', '开箱破损', '发货完好', now() + interval '7 days')
                """, AFTER_SALE_ID, ORDER_ID);
        jdbc.update("""
                INSERT INTO commerce.after_sale_event (id, after_sale_id, from_status, to_status, actor_type, actor_id)
                VALUES (?, ?, NULL, 'REQUESTED', 'BUYER', ?)
                """, BUYER_EVENT_ID, AFTER_SALE_ID, BUYER_ID);
        jdbc.update("""
                INSERT INTO commerce.after_sale_event (id, after_sale_id, from_status, to_status, actor_type, actor_id, note)
                VALUES (?, ?, 'REQUESTED', 'REJECTED', 'MERCHANT', ?, '发货完好')
                """, MERCHANT_EVENT_ID, AFTER_SALE_ID, MERCHANT_OWNER_ID);

        insertPrivateAsset(BUYER_EVIDENCE_ASSET_ID, BUYER_ID, "buyer-damage.jpg");
        insertPrivateAsset(MERCHANT_EVIDENCE_ASSET_ID, MERCHANT_OWNER_ID, "merchant-qc.png");

        jdbc.update("""
                INSERT INTO commerce.after_sale_event_evidence (event_id, media_asset_id, sort_order)
                VALUES (?, ?, 0), (?, ?, 0)
                """, BUYER_EVENT_ID, BUYER_EVIDENCE_ASSET_ID, MERCHANT_EVENT_ID, MERCHANT_EVIDENCE_ASSET_ID);
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    @Test
    void onlyBuyerMerchantAndAdminCanReadAfterSaleEvidenceAssets() {
        AuthenticatedAccount buyer = account(BUYER_ID, "USER");
        AuthenticatedAccount merchant = account(MERCHANT_OWNER_ID, "USER");
        AuthenticatedAccount admin = account(ADMIN_ID, "ADMIN");
        AuthenticatedAccount outsider = account(OUTSIDER_ID, "USER");

        for (long assetId : List.of(BUYER_EVIDENCE_ASSET_ID, MERCHANT_EVIDENCE_ASSET_ID)) {
            AuthorizeMediaAssetUseCase.AuthorizedAsset buyerDecision =
                    authorization.authorize(assetId, false, null, buyer, a -> true);
            assertThat(buyerDecision).isNotNull();
            assertThat(buyerDecision.exposure()).isEqualTo(MediaDeliveryPort.Exposure.RESTRICTED);

            AuthorizeMediaAssetUseCase.AuthorizedAsset merchantDecision =
                    authorization.authorize(assetId, false, null, merchant, a -> true);
            assertThat(merchantDecision).isNotNull();
            assertThat(merchantDecision.exposure()).isEqualTo(MediaDeliveryPort.Exposure.RESTRICTED);

            AuthorizeMediaAssetUseCase.AuthorizedAsset adminDecision =
                    authorization.authorize(assetId, false, null, admin, a -> true);
            assertThat(adminDecision).isNotNull();
            assertThat(adminDecision.exposure()).isEqualTo(MediaDeliveryPort.Exposure.RESTRICTED);

            // 非参与方与游客一律拒绝（MediaAssetContentController 据此返回 404）
            assertThat(authorization.authorize(assetId, false, null, outsider, a -> true)).isNull();
            assertThat(authorization.authorize(assetId, false, null, null, a -> true)).isNull();
        }
    }

    private void insertPrivateAsset(long assetId, long ownerId, String filename) {
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_location_code, bucket_name, storage_key,
                                                 original_filename, media_kind, mime_type, byte_size, sha256,
                                                 status, metadata, publicly_readable)
                VALUES (?, ?, 'local-default', '', ?, ?, 'IMAGE', 'image/jpeg', 65536, repeat('b', 64),
                        'READY', '{}'::jsonb, false)
                """, assetId, ownerId, "test/evidence/" + assetId + "/" + filename, filename);
    }

    private void cleanUp() {
        jdbc.update("DELETE FROM commerce.after_sale WHERE id = ?", AFTER_SALE_ID);
        jdbc.update("DELETE FROM commerce.shop_order WHERE id = ?", ORDER_ID);
        jdbc.update("DELETE FROM commerce.merchant WHERE id = ?", MERCHANT_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?)",
                BUYER_EVIDENCE_ASSET_ID, MERCHANT_EVIDENCE_ASSET_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?, ?)",
                BUYER_ID, MERCHANT_OWNER_ID, OUTSIDER_ID, ADMIN_ID);
    }

    private static AuthenticatedAccount account(long id, String role) {
        AuthenticatedAccount account = mock(AuthenticatedAccount.class);
        when(account.getId()).thenReturn(id);
        when(account.getUsername()).thenReturn("probe_" + id);
        when(account.getRole()).thenReturn(role);
        when(account.getTokenVersion()).thenReturn(1L);
        return account;
    }
}
