package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.adapter.in.web.DownloadRateGuard;
import com.eypasoft.euframe.content.adapter.in.web.MediaAccessGrantController;
import com.eypasoft.euframe.content.adapter.in.web.MediaAssetContentController;
import com.eypasoft.euframe.content.adapter.in.web.MediaDownloadTickets;
import com.eypasoft.euframe.content.adapter.in.web.MediaRequestPolicy;
import com.eypasoft.euframe.content.adapter.in.web.MediaSessionCookies;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.application.query.ContentBodyAccessService;
import com.eypasoft.euframe.content.application.query.MediaAssetAccessService;
import com.eypasoft.euframe.content.application.query.MediaAssetAuthorizationService;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import tools.jackson.databind.json.JsonMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies against real PostgreSQL that:
 * <ul>
 *     <li>{@link JdbcMediaAssetReader} loads {@code content.media_asset.publicly_readable}.</li>
 *     <li>Gateway inline requests execute 0 visibility queries for {@code publicly_readable} assets and 1 short-circuited
 *         visibility query for referenced non-public assets across both content and grant controllers.</li>
 *     <li>{@code EXPLAIN (ANALYZE, BUFFERS)} confirms public fast-path matches skip {@code content.article_media}
 *         and {@code content.literature_chapter} branches.</li>
 * </ul>
 */
class MediaVisibilityPerformanceIntegrationTest {

    private static final String SITE = "https://eqmemory.cn";
    private static final String SESSION = "sZ0wJ8m2Qy3vX1tK7pL4nR9cF6hD5bG2aE8uW0iO3yT";

    private static final long AUTHOR_ID = 9_850_001L;
    private static final long MEMBER_ID = 9_850_002L;

    private static final long PUBLIC_ASSET_ID = 9_851_001L;
    private static final long PRODUCT_ASSET_ID = 9_851_002L;
    private static final long ARTICLE_ASSET_ID = 9_851_003L;
    private static final long MEMBERS_ONLY_ASSET_ID = 9_851_004L;
    private static final long ADULT_ASSET_ID = 9_851_005L;
    private static final long ORDER_LINE_ASSET_ID = 9_851_006L;
    private static final List<Long> ASSET_IDS = List.of(
            PUBLIC_ASSET_ID, PRODUCT_ASSET_ID, ARTICLE_ASSET_ID,
            MEMBERS_ONLY_ASSET_ID, ADULT_ASSET_ID, ORDER_LINE_ASSET_ID
    );

    private static final long PUBLIC_ARTICLE_ID = 9_852_001L;
    private static final long MEMBERS_ONLY_ARTICLE_ID = 9_852_002L;
    private static final long ADULT_ARTICLE_ID = 9_852_003L;
    private static final List<Long> ARTICLE_IDS = List.of(
            PUBLIC_ARTICLE_ID, MEMBERS_ONLY_ARTICLE_ID, ADULT_ARTICLE_ID
    );

    private static final long MERCHANT_ID = 9_853_001L;
    private static final long PRODUCT_ID = 9_854_001L;
    private static final long ORDER_ID = 9_855_001L;
    private static final long ORDER_LINE_ID = 9_856_001L;

    private JdbcTemplate rawJdbc;
    private List<String> executedSql;
    private JdbcMediaAssetReader assetReader;
    private JdbcMediaAssetVisibilityReader visibilityReader;
    private MediaAssetAuthorizationService authorization;
    private MediaAssetContentController contentController;
    private MediaAccessGrantController grantController;
    private MediaDeliveryPort delivery;

    @BeforeEach
    void setUp() {
        DataSource realDataSource = PostgresIntegrationDatabase.dataSource();
        rawJdbc = new JdbcTemplate(realDataSource);
        executedSql = Collections.synchronizedList(new ArrayList<>());
        DataSource countingDataSource = recordingDataSource(realDataSource, executedSql);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(countingDataSource);

        assetReader = new JdbcMediaAssetReader(named, JsonMapper.builder().build());
        visibilityReader = new JdbcMediaAssetVisibilityReader(named);
        var downloadReader = new JdbcContentDownloadReader(named);
        var articleAccessReader = new JdbcArticleAccessReader(named);
        var bodyPolicy = new JsoupContentBodyPolicy();
        var bodyAccess = new ContentBodyAccessService(bodyPolicy, (articleId, userId) -> false, userId -> Optional.empty());
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        var memberView = mock(com.eypasoft.euframe.user.api.IdentityAccountView.class);
        when(memberView.id()).thenReturn(MEMBER_ID);
        when(memberView.role()).thenReturn("USER");
        when(memberView.active()).thenReturn(true);
        when(accounts.findById(MEMBER_ID)).thenReturn(Optional.of(memberView));
        GetViewerContentRatingUseCase ratings = viewer -> viewer == null ? ContentRating.TEEN : ContentRating.ADULT;
        var contentPolicy = new ContentAccessPolicy(RuntimeSettingsProvider.DEFAULTS, accounts, ratings, articleAccessReader);
        var accessService = new MediaAssetAccessService(visibilityReader, bodyPolicy, bodyAccess, downloadReader, contentPolicy);
        authorization = new MediaAssetAuthorizationService(assetReader, accessService, ratings);

        delivery = mock(MediaDeliveryPort.class);
        when(delivery.deliversThroughGateway(any())).thenReturn(true);
        when(delivery.sessionCookieDomain()).thenReturn(Optional.empty());
        when(delivery.gatewayLink(any(), any(), any(), any())).thenAnswer(invocation -> {
            MediaDeliveryPort.Exposure exposure = invocation.getArgument(3);
            return new MediaDeliveryPort.AccessGrant(
                    "https://file.example.test/v2/o/" + exposure.name().toLowerCase(),
                    Instant.parse("2026-07-19T01:00:00Z")
            );
        });

        contentController = new MediaAssetContentController(
                authorization,
                mock(ObjectStorageProviderRegistry.class),
                delivery,
                new MediaSessionCookies(true, delivery),
                new MediaRequestPolicy(List.of(SITE)),
                mock(MediaDownloadTickets.class)
        );
        grantController = new MediaAccessGrantController(
                authorization,
                delivery,
                mock(DownloadRateGuard.class),
                new ClientIpResolver("127.0.0.1,::1"),
                new MediaSessionCookies(true, delivery),
                mock(MediaDownloadTickets.class),
                mock(JwtUtil.class)
        );

        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanup();
    }

    @Test
    void jdbcMediaAssetReaderLoadsPubliclyReadableFlag() {
        MediaAsset publicAsset = assetReader.findById(PUBLIC_ASSET_ID).orElseThrow();
        MediaAsset nonPublicAsset = assetReader.findById(ARTICLE_ASSET_ID).orElseThrow();

        assertThat(publicAsset.publiclyReadable()).isTrue();
        assertThat(nonPublicAsset.publiclyReadable()).isFalse();
    }

    @Test
    void gatewayAuthorizationCountsZeroVisibilityQueriesForPublicAndOneForNonPublic() {
        // 1. publicly_readable asset (guest) -> 0 visibility queries, PUBLIC
        executedSql.clear();
        var guestPublic = contentController.content(PUBLIC_ASSET_ID, "inline", null, null,
                gatewayRequest(), new MockHttpServletResponse());
        assertThat(guestPublic.getStatusCode()).isEqualTo(HttpStatus.TEMPORARY_REDIRECT);
        assertThat(guestPublic.getHeaders().getCacheControl()).isEqualTo("max-age=3600, private");
        assertThat(visibilityQueryCount()).isZero();

        executedSql.clear();
        var guestPublicGrant = grantController.issue(PUBLIC_ASSET_ID,
                new MediaAccessGrantController.Request(MediaAccessGrantController.Purpose.PREVIEW, null),
                null, new MockHttpServletRequest(), new MockHttpServletResponse());
        assertThat(guestPublicGrant.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(visibilityQueryCount()).isZero();

        // 2. Listed product image (guest, publicly_readable=false) -> 1 visibility query, PUBLIC
        executedSql.clear();
        var guestProduct = contentController.content(PRODUCT_ASSET_ID, "inline", null, null,
                gatewayRequest(), new MockHttpServletResponse());
        assertThat(guestProduct.getStatusCode()).isEqualTo(HttpStatus.TEMPORARY_REDIRECT);
        assertThat(guestProduct.getHeaders().getCacheControl()).isEqualTo("max-age=3600, private");
        assertThat(visibilityQueryCount()).isEqualTo(1);

        // 3. Authenticated member with ADULT pass across all visibility scenarios -> 0 for public, 1 for non-public
        AuthenticatedAccount member = mock(AuthenticatedAccount.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        when(member.getRole()).thenReturn("USER");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(member, null, List.of()));

        assertGatewayContentAndGrant(PUBLIC_ASSET_ID, member, 0, "max-age=3600, private", "public");
        assertGatewayContentAndGrant(PRODUCT_ASSET_ID, member, 1, "max-age=3600, private", "public");
        assertGatewayContentAndGrant(ARTICLE_ASSET_ID, member, 1, "max-age=3600, private", "public");
        assertGatewayContentAndGrant(MEMBERS_ONLY_ASSET_ID, member, 1, "max-age=600, private", "restricted");
        assertGatewayContentAndGrant(ADULT_ASSET_ID, member, 1, "max-age=600, private", "restricted");
        assertGatewayContentAndGrant(ORDER_LINE_ASSET_ID, member, 1, "max-age=600, private", "restricted");
    }

    @Test
    void explainAnalyzeConfirmsPublicFastPathSkipsArticleMediaAndLiteratureChapter() {
        String rewrittenSql = """
                EXPLAIN (ANALYZE, BUFFERS)
                WITH public_match AS MATERIALIZED (
                    SELECT 0::bigint AS article_id, 0::bigint AS author_id, true AS inline_public,
                           NULL::text AS body_html, false AS viewer_scoped
                    WHERE EXISTS (
                        SELECT 1 FROM content.media_asset asset
                        WHERE asset.id = ? AND asset.publicly_readable
                    )
                    OR EXISTS (
                        SELECT 1 FROM content.site_media_reference ref
                        JOIN content.media_asset asset ON asset.id = ref.asset_id
                        WHERE ref.source_kind = 'system.configuration'
                          AND ref.asset_id = ?
                          AND asset.status = 'READY'
                          AND asset.media_kind = 'IMAGE'
                    )
                    OR EXISTS (
                        SELECT 1 FROM content.document_image i
                        JOIN content.document d ON d.id = i.document_id
                        WHERE i.asset_id = ? AND d.status = 'PUBLISHED'
                    )
                    OR EXISTS (
                        SELECT 1 FROM commerce.product_description_image image
                        JOIN commerce.product product ON product.id = image.product_id
                        JOIN commerce.merchant merchant ON merchant.id = product.merchant_id
                        WHERE image.asset_id = ? AND product.status = 'LISTED'
                          AND merchant.status = 'ACTIVE'
                    )
                    OR EXISTS (
                        SELECT 1 FROM commerce.product_media_asset image
                        JOIN commerce.product product ON product.id = image.product_id
                        JOIN commerce.merchant merchant ON merchant.id = product.merchant_id
                        WHERE image.asset_id = ? AND product.status = 'LISTED'
                          AND merchant.status = 'ACTIVE'
                    )
                )
                SELECT article_id, author_id, inline_public, body_html, viewer_scoped
                FROM public_match
                UNION ALL
                SELECT 0::bigint, 0::bigint, true, NULL::text, true
                WHERE NOT EXISTS (SELECT 1 FROM public_match)
                  AND ? > 0
                  AND EXISTS (
                      SELECT 1 FROM content.site_media_reference ref
                      JOIN commerce.order_line line
                          ON ref.source_kind = 'commerce.order_line' AND line.id = ref.source_id::bigint
                      JOIN commerce.shop_order ord ON ord.id = line.order_id
                      LEFT JOIN commerce.merchant merchant ON merchant.id = ord.merchant_id
                      WHERE ref.asset_id = ?
                        AND (ord.buyer_user_id = ? OR merchant.owner_user_id = ?)
                  )
                UNION ALL
                SELECT a.id, a.author_id,
                    bool_or(media.source_kind NOT IN ('ARTICLE_ASSET', 'LITERATURE_CHAPTER_IMAGE')
                        OR media.role = 'PROMOTION') AS inline_public,
                    CASE WHEN a.article_type = 'LITERATURE' THEN
                             CASE WHEN a.body_html LIKE '%data-hide%' OR EXISTS (
                                 SELECT 1 FROM content.literature_chapter ch
                                 JOIN content.literature_chapter_image cbi ON cbi.chapter_id = ch.id
                                 WHERE ch.article_id = a.id AND cbi.asset_id = ?
                                     AND ch.body_html LIKE '%data-hide%')
                             THEN concat_ws('', a.body_html, (SELECT string_agg(ch.body_html, '')
                                 FROM content.literature_chapter ch
                                 JOIN content.literature_chapter_image cbi ON cbi.chapter_id = ch.id
                                 WHERE ch.article_id = a.id AND cbi.asset_id = ?)) END
                         WHEN a.body_html LIKE '%data-hide%' THEN a.body_html END AS body_html,
                    (a.visibility = 'MEMBERS_ONLY') AS viewer_scoped
                FROM content.article_media media
                JOIN content.article a ON a.id = media.article_id
                WHERE NOT EXISTS (SELECT 1 FROM public_match)
                  AND media.asset_id = ? AND a.status = 'PUBLISHED' AND a.deleted_at IS NULL
                  AND (a.visibility IN ('PUBLIC', 'UNLISTED') OR (a.visibility = 'MEMBERS_ONLY' AND ? > 0))
                  AND a.content_rating IN ('GENERAL', 'TEEN')
                  AND media.source_kind <> 'ARTICLE_DOWNLOAD'
                  AND (media.source_kind <> 'ARTICLE_ASSET' OR media.role IN ('BODY_IMAGE', 'PROMOTION') OR NOT EXISTS (
                      SELECT 1 FROM content.article_download d WHERE d.article_id = a.id AND d.asset_id = ?))
                GROUP BY a.id
                """;

        List<String> productPlan = rawJdbc.queryForList(rewrittenSql, String.class,
                PRODUCT_ASSET_ID, PRODUCT_ASSET_ID, PRODUCT_ASSET_ID, PRODUCT_ASSET_ID, PRODUCT_ASSET_ID,
                MEMBER_ID, PRODUCT_ASSET_ID, MEMBER_ID, MEMBER_ID,
                PRODUCT_ASSET_ID, PRODUCT_ASSET_ID, PRODUCT_ASSET_ID, MEMBER_ID, PRODUCT_ASSET_ID);
        String planText = String.join("\n", productPlan);
        assertThat(planText).contains("never executed");

        // 50-request JDBC query count benchmark across public, product, and article assets
        AuthenticatedAccount member = mock(AuthenticatedAccount.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        when(member.getRole()).thenReturn("USER");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(member, null, List.of()));

        executedSql.clear();
        for (int i = 0; i < 50; i++) {
            contentController.content(PUBLIC_ASSET_ID, "inline", null, null, gatewayRequest(), new MockHttpServletResponse());
        }
        assertThat(visibilityQueryCount()).isZero();

        executedSql.clear();
        for (int i = 0; i < 50; i++) {
            contentController.content(PRODUCT_ASSET_ID, "inline", null, null, gatewayRequest(), new MockHttpServletResponse());
        }
        assertThat(visibilityQueryCount()).isEqualTo(50);

        executedSql.clear();
        for (int i = 0; i < 50; i++) {
            contentController.content(ARTICLE_ASSET_ID, "inline", null, null, gatewayRequest(), new MockHttpServletResponse());
        }
        assertThat(visibilityQueryCount()).isEqualTo(50);
    }

    private void assertGatewayContentAndGrant(long assetId, AuthenticatedAccount member,
                                              int expectedVisibilityQueries,
                                              String expectedCacheControl,
                                              String expectedExposureSlug) {
        executedSql.clear();
        var contentResp = contentController.content(assetId, "inline", null, null,
                gatewayRequest(), new MockHttpServletResponse());
        assertThat(contentResp.getStatusCode()).isEqualTo(HttpStatus.TEMPORARY_REDIRECT);
        assertThat(contentResp.getHeaders().getCacheControl()).isEqualTo(expectedCacheControl);
        assertThat(contentResp.getHeaders().getLocation().toString()).endsWith("/" + expectedExposureSlug);
        assertThat(visibilityQueryCount()).isEqualTo(expectedVisibilityQueries);

        executedSql.clear();
        var grantResp = grantController.issue(assetId,
                new MediaAccessGrantController.Request(MediaAccessGrantController.Purpose.PREVIEW, null),
                member, new MockHttpServletRequest(), new MockHttpServletResponse());
        assertThat(grantResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(grantResp.getBody().data().url()).endsWith("/" + expectedExposureSlug);
        assertThat(visibilityQueryCount()).isEqualTo(expectedVisibilityQueries);
    }

    private long visibilityQueryCount() {
        return executedSql.stream().filter(sql -> sql.contains("content.article_media")).count();
    }

    private static MockHttpServletRequest gatewayRequest() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Sec-Fetch-Site", "same-origin");
        req.addHeader("Sec-Fetch-Dest", "image");
        req.addHeader("Sec-Fetch-Mode", "no-cors");
        req.setCookies(new Cookie("euframe_media", SESSION));
        return req;
    }

    private static DataSource recordingDataSource(DataSource delegate, List<String> log) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection connection) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (connProxy, connMethod, connArgs) -> {
                                    if ("prepareStatement".equals(connMethod.getName())
                                            && connArgs != null && connArgs.length > 0 && connArgs[0] instanceof String sql) {
                                        log.add(sql);
                                    }
                                    return connMethod.invoke(connection, connArgs);
                                });
                    }
                    return result;
                });
    }

    private void seed() {
        rawJdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status, created_at, updated_at, version, token_version
                ) VALUES (?, 'vis_perf_author', 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0),
                         (?, 'vis_perf_member', 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR_ID, MEMBER_ID);

        insertAsset(PUBLIC_ASSET_ID, true);
        insertAsset(PRODUCT_ASSET_ID, false);
        insertAsset(ARTICLE_ASSET_ID, false);
        insertAsset(MEMBERS_ONLY_ASSET_ID, false);
        insertAsset(ADULT_ASSET_ID, false);
        insertAsset(ORDER_LINE_ASSET_ID, false);

        insertArticle(PUBLIC_ARTICLE_ID, "PUBLIC", "GENERAL", ARTICLE_ASSET_ID);
        insertArticle(MEMBERS_ONLY_ARTICLE_ID, "MEMBERS_ONLY", "GENERAL", MEMBERS_ONLY_ASSET_ID);
        insertArticle(ADULT_ARTICLE_ID, "PUBLIC", "ADULT", ADULT_ASSET_ID);

        rawJdbc.update("""
                INSERT INTO commerce.merchant (id, owner_user_id, display_name, status)
                VALUES (?, ?, 'Perf Shop', 'ACTIVE')
                """, MERCHANT_ID, AUTHOR_ID);
        rawJdbc.update("""
                INSERT INTO commerce.product (id, merchant_id, title, status, listed_at)
                VALUES (?, ?, 'Perf Plush', 'LISTED', CURRENT_TIMESTAMP)
                """, PRODUCT_ID, MERCHANT_ID);
        rawJdbc.update("""
                INSERT INTO commerce.product_media_asset (product_id, asset_id)
                VALUES (?, ?)
                """, PRODUCT_ID, PRODUCT_ASSET_ID);

        rawJdbc.update("""
                INSERT INTO commerce.shop_order (id, order_no, buyer_user_id, merchant_id, status)
                VALUES (?, 'ORD-VIS-PERF-001', ?, ?, 'PENDING_PAYMENT')
                """, ORDER_ID, MEMBER_ID, MERCHANT_ID);
        rawJdbc.update("""
                INSERT INTO commerce.order_line (
                    id, order_id, product_id, product_title, sku_name, unit_price_amount, quantity, line_total_amount
                ) VALUES (?, ?, ?, 'Perf Plush', 'Default', 10.00, 1, 10.00)
                """, ORDER_LINE_ID, ORDER_ID, PRODUCT_ID);
        rawJdbc.update("""
                INSERT INTO content.site_media_reference (source_kind, source_id, asset_id)
                VALUES ('commerce.order_line', ?, ?)
                """, String.valueOf(ORDER_LINE_ID), ORDER_LINE_ASSET_ID);
    }

    private void insertAsset(long id, boolean publiclyReadable) {
        rawJdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, mime_type, byte_size, sha256, status, publicly_readable
                ) VALUES (?, ?, 'r2-legacy', 'wordpress', ?, 'img.jpg', 'IMAGE', 'image/jpeg', 128, ?, 'READY', ?)
                """, id, AUTHOR_ID, "uploads/perf/" + id + ".jpg",
                Long.toHexString(id).repeat(64).substring(0, 64), publiclyReadable);
    }

    private void insertArticle(long id, String visibility, String rating, long coverAssetId) {
        rawJdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, content_rating, title, summary, body_html,
                    cover_asset_id, published_at
                ) VALUES (?, ?, 'GALLERY', 'PUBLISHED', ?, ?, 'Perf Article', 'Summary', '<p>Body</p>', ?, '2026-07-18T00:00:00Z')
                """, id, AUTHOR_ID, visibility, rating, coverAssetId);
    }

    private void cleanup() {
        if (rawJdbc == null) return;
        rawJdbc.update("DELETE FROM content.site_media_reference WHERE source_kind = 'commerce.order_line' AND source_id = ?",
                String.valueOf(ORDER_LINE_ID));
        rawJdbc.update("DELETE FROM commerce.order_line WHERE id = ?", ORDER_LINE_ID);
        rawJdbc.update("DELETE FROM commerce.shop_order WHERE id = ?", ORDER_ID);
        rawJdbc.update("DELETE FROM commerce.product_media_asset WHERE product_id = ?", PRODUCT_ID);
        rawJdbc.update("DELETE FROM commerce.product WHERE id = ?", PRODUCT_ID);
        rawJdbc.update("DELETE FROM commerce.merchant WHERE id = ?", MERCHANT_ID);
        ARTICLE_IDS.forEach(id -> rawJdbc.update("DELETE FROM content.article WHERE id = ?", id));
        ASSET_IDS.forEach(id -> rawJdbc.update("DELETE FROM content.media_asset WHERE id = ?", id));
        rawJdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, MEMBER_ID);
    }
}
