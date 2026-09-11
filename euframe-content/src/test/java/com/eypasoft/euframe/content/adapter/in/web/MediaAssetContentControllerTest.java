package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.net.URI;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MediaAssetContentControllerTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void issuesNoStoreAccessUrlForPublishedAsset() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        MediaAsset asset = asset();
        Instant expiresAt = Instant.parse("2026-07-19T01:00:00Z");
        when(assets.findById(55)).thenReturn(Optional.of(asset));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        when(delivery.issueAccess(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE)))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://download.example.test/media", expiresAt));

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .accessUrl(55, "inline");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("https://download.example.test/media", response.getBody().url());
        assertEquals(expiresAt, response.getBody().expiresAt());
        assertEquals("no-referrer", response.getHeaders().getFirst("Referrer-Policy"));
        assertEquals("no-store", response.getHeaders().getCacheControl());
    }

    @Test
    void streamsAuthorizedSingleRangeThroughControlledEndpoint() throws Exception {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        MediaAsset asset = asset();
        byte[] content = "0123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        StorageObjectRef object = new StorageObjectRef(asset.storageKey(), asset.providerObjectId());
        when(assets.findById(55)).thenReturn(Optional.of(asset));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        when(providers.require("PAN123")).thenReturn(provider);
        when(provider.headObject(object)).thenReturn(Optional.of(new ObjectStat(content.length, "video/mp4", null, null)));
        when(provider.openObjectForInspection(object)).thenReturn(new ByteArrayInputStream(content));

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", "bytes=2-5", null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);

        assertEquals(HttpStatus.PARTIAL_CONTENT, response.getStatusCode());
        assertEquals("bytes 2-5/10", response.getHeaders().getFirst("Content-Range"));
        assertEquals("2345", output.toString(java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    void concealsUnpublishedAssetFromAnonymousRequest() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(false);

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", null, null);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verify(access).isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class));
    }

    @Test
    void redirectsLegacyRemoteContentWithoutResolvingAStorageProvider() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        MediaAsset asset = legacyAsset("https://legacy.example.test/covers/6907.jpg");
        when(assets.findById(55)).thenReturn(Optional.of(asset));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", null, null);

        assertEquals(HttpStatus.TEMPORARY_REDIRECT, response.getStatusCode());
        assertEquals(URI.create("https://legacy.example.test/covers/6907.jpg"),
                response.getHeaders().getLocation());
        // 跳转目标是公网 CDN 地址、本身不带鉴权，所以缓存策略与正文一致。
        assertEquals("no-cache, must-revalidate, private", response.getHeaders().getCacheControl());
        assertEquals("\"s" + "a".repeat(64) + "-i\"", response.getHeaders().getETag());
        verifyNoInteractions(providers, delivery);
    }

    @Test
    void servesBytesWithContentAddressedEntityTag() throws Exception {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        MediaAsset asset = asset();
        byte[] content = "0123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        StorageObjectRef object = new StorageObjectRef(asset.storageKey(), asset.providerObjectId());
        when(assets.findById(55)).thenReturn(Optional.of(asset));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        when(providers.require("PAN123")).thenReturn(provider);
        when(provider.headObject(object)).thenReturn(Optional.of(new ObjectStat(content.length, "video/mp4", null, null)));
        when(provider.openObjectForInspection(object)).thenReturn(new ByteArrayInputStream(content));

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", null, null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("\"s" + "a".repeat(64) + "-i\"", response.getHeaders().getETag());
        assertEquals("no-cache, must-revalidate, private", response.getHeaders().getCacheControl());
    }

    @Test
    void answersMatchingConditionalRequestWithoutTouchingStorage() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", null, "W/\"s" + "a".repeat(64) + "-i\", \"other\"");

        assertEquals(HttpStatus.NOT_MODIFIED, response.getStatusCode());
        // 304 不读存储，但**必须**已经过鉴权——ETag 不能短路授权。
        verify(access).isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class));
        verifyNoInteractions(providers, delivery);
    }

    @Test
    void refusesConditionalShortCircuitForUnauthorizedAsset() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(false);

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", null, "\"s" + "a".repeat(64) + "-i\"");

        // 带着正确 ETag 也拿不到 304，只能是 404：条件请求不是绕过鉴权的后门。
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }

    @Test
    void distinguishesInlineAndAttachmentRepresentationsInEntityTag() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(assets.findById(55)).thenReturn(Optional.of(legacyAsset("https://legacy.example.test/c.jpg")));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        var controller = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard());

        String inlineTag = controller.content(55, "inline", null, null).getHeaders().getETag();
        String attachmentTag = controller.content(55, "attachment", null, null).getHeaders().getETag();

        assertEquals("\"s" + "a".repeat(64) + "-i\"", inlineTag);
        assertEquals("\"s" + "a".repeat(64) + "-a\"", attachmentTag);
        // 用 inline 的 ETag 请求 attachment 表示，不能命中 304。
        assertEquals(HttpStatus.TEMPORARY_REDIRECT,
                controller.content(55, "attachment", null, inlineTag).getStatusCode());
    }

    @Test
    void skipsConditionalHandlingForRangeRequests() throws Exception {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        MediaAsset asset = asset();
        byte[] content = "0123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        StorageObjectRef object = new StorageObjectRef(asset.storageKey(), asset.providerObjectId());
        when(assets.findById(55)).thenReturn(Optional.of(asset));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        when(providers.require("PAN123")).thenReturn(provider);
        when(provider.headObject(object)).thenReturn(Optional.of(new ObjectStat(content.length, "video/mp4", null, null)));
        when(provider.openObjectForInspection(object)).thenReturn(new ByteArrayInputStream(content));

        // 播放器拖动时会同时带 Range 与 If-None-Match；206 的表示是"某一段"，
        // 用完整表示的 ETag 判定会错误地回 304，导致视频卡住。
        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", "bytes=2-5", "\"s" + "a".repeat(64) + "-i\"");

        assertEquals(HttpStatus.PARTIAL_CONTENT, response.getStatusCode());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        assertEquals("2345", output.toString(java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    void rejectsUnsafeLegacyRemoteContentUrl() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(assets.findById(55)).thenReturn(Optional.of(legacyAsset("file:///etc/passwd")));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);

        org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                        .content(55, "inline", null, null));
        verifyNoInteractions(providers, delivery);
    }

    /**
     * 迁入的 6939 个资产 sha256 全是 64 个 0（迁移时无法为远程 URL 算摘要，distinct sha256 = 1）。
     * 直接把它当 ETag 会得到一个恒等的假验证器，所以占位摘要必须回退到 id + updated_at。
     */
    @Test
    void fallsBackToRowIdentityWhenContentDigestIsAMigrationPlaceholder() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        Instant updatedAt = Instant.parse("2026-07-19T00:00:00Z");
        when(assets.findById(55)).thenReturn(Optional.of(placeholderDigestAsset(55, updatedAt)));
        when(assets.findById(56)).thenReturn(Optional.of(placeholderDigestAsset(56, updatedAt)));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        when(access.isAttachedToPublishedReadableArticle(eq(56L), any(ContentRating.class))).thenReturn(true);
        var controller = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard());

        String first = controller.content(55, "inline", null, null).getHeaders().getETag();
        String second = controller.content(56, "inline", null, null).getHeaders().getETag();

        assertEquals("\"v55-" + updatedAt.toEpochMilli() + "-i\"", first);
        // 关键：两个不同资产必须拿到不同 ETag，否则校验形同虚设
        assertNotEquals(first, second);
    }

    /**
     * 分级门禁必须走到 SQL 层：控制器把解析出的查看者分级原样传给 access reader，
     * reader 按它过滤。这里断言"传下去的就是解析出来的那一档"，防止中途被顶成宽档。
     */
    @Test
    void forwardsResolvedViewerRatingIntoMediaAccessCheck() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        // 挂在 ADULT 文章下的资产：对 GENERAL 上限的查看者，reader 判为不可读
        when(access.isAttachedToPublishedReadableArticle(eq(55L), eq(ContentRating.GENERAL))).thenReturn(false);

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), downloadGuard())
                .content(55, "inline", null, null);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verify(access).isAttachedToPublishedReadableArticle(eq(55L), eq(ContentRating.GENERAL));
        verifyNoInteractions(providers, delivery);
    }

    /** 未登录场景的解析结果固定为 GENERAL（本测试类不铺 SecurityContext）。 */
    @Test
    void downloadUrlIssuesAttachmentGrantForAuthorizedAsset() {
        MediaAssetReader assets = mock(MediaAssetReader.class);
        MediaAssetAccessReader access = mock(MediaAssetAccessReader.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
        DownloadRateGuard guard = mock(DownloadRateGuard.class);
        MediaAsset asset = asset();
        Instant expiresAt = Instant.parse("2026-07-19T01:00:00Z");
        when(assets.findById(55)).thenReturn(Optional.of(asset));
        when(access.isAttachedToPublishedReadableArticle(eq(55L), any(ContentRating.class))).thenReturn(true);
        when(delivery.download(asset))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://download.example.test/attach", expiresAt));

        var response = new MediaAssetContentController(assets, access, viewerRatings(), providers, delivery, clientIpResolver(), guard)
                .downloadUrl(55, new org.springframework.mock.web.MockHttpServletRequest());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("https://download.example.test/attach", response.getBody().url());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verify(guard).enforce(any(), any());
    }

    private static GetViewerContentRatingUseCase viewerRatings() {
        return viewer -> ContentRating.GENERAL;
    }

    // 纯工具、无副作用：用真实实例（与本文件 viewerRatings() 同风格），
    // 对 MockHttpServletRequest 会真实解析出 127.0.0.1，比 mock 返回 null 更贴近生产。
    private static ClientIpResolver clientIpResolver() {
        return new ClientIpResolver("127.0.0.1,::1");
    }

    private static DownloadRateGuard downloadGuard() {
        return mock(DownloadRateGuard.class);
    }

    private MediaAsset placeholderDigestAsset(long id, Instant updatedAt) {
        return new MediaAsset(
                id, 9, "LEGACY_REMOTE", "", "https://legacy.example.test/a/" + id + ".jpg", null, "cover.jpg",
                MediaKind.IMAGE, "image/jpeg", 100, "0".repeat(64), null, null, null,
                MediaAssetStatus.READY, Map.of(), Instant.parse("2026-07-18T00:00:00Z"), updatedAt, 0
        );
    }

    private MediaAsset asset() {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                55, 9, "PAN123", "0", "content/9/video.mp4", "123456", "video.mp4",
                MediaKind.VIDEO, "video/mp4", 100, "a".repeat(64), null, null, 1_000L,
                MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }

    private MediaAsset legacyAsset(String url) {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                55, 9, "LEGACY_REMOTE", "", url, null, "cover.jpg",
                MediaKind.IMAGE, "image/jpeg", 100, "a".repeat(64), null, null, 1_000L,
                MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }
}
