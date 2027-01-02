package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.query.MediaAssetAuthorizationService;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MediaAssetContentControllerTest {

    private static final String SITE = "https://eqmemory.cn";
    private static final String SESSION = "sZ0wJ8m2Qy3vX1tK7pL4nR9cF6hD5bG2aE8uW0iO3yT";

    private final MediaAssetReader assets = mock(MediaAssetReader.class);
    private final MediaAssetAccessReader access = mock(MediaAssetAccessReader.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
    private final MediaDeliveryPort delivery = mock(MediaDeliveryPort.class);
    private final DownloadRateGuard guard = mock(DownloadRateGuard.class);
    private final MediaDownloadTickets downloadTickets = mock(MediaDownloadTickets.class);
    private final MediaAssetContentController controller = new MediaAssetContentController(
            new MediaAssetAuthorizationService(assets, access, viewerRatings()), providers, delivery,
            new MediaSessionCookies(true, java.util.Optional::empty), new MediaRequestPolicy(List.of(SITE)), downloadTickets);

    private final MediaAccessGrantController grants = new MediaAccessGrantController(
            new MediaAssetAuthorizationService(assets, access, viewerRatings()), delivery, guard,
            new ClientIpResolver("127.0.0.1,::1"), new MediaSessionCookies(true, java.util.Optional::empty), downloadTickets, mock(JwtUtil.class));

    private org.springframework.http.ResponseEntity<com.eypasoft.euframe.common.response.ApiData<MediaAccessGrantController.Grant>> preview(long id) {
        return grants.issue(id, new MediaAccessGrantController.Request(MediaAccessGrantController.Purpose.PREVIEW, null),
                account(), new MockHttpServletRequest(), new MockHttpServletResponse());
    }

    private org.springframework.http.ResponseEntity<com.eypasoft.euframe.common.response.ApiData<MediaAccessGrantController.Grant>> download(
            long id, Long articleId, MockHttpServletRequest request, MockHttpServletResponse response) {
        return grants.issue(id, new MediaAccessGrantController.Request(MediaAccessGrantController.Purpose.DOWNLOAD, articleId),
                account(), request, response);
    }

    private AuthenticatedAccount account() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof AuthenticatedAccount user ? user : null;
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void previewGrantGivesTheAddressAPageMayEmbed() {
        MediaAsset asset = asset();
        Instant expiresAt = Instant.parse("2026-07-19T01:00:00Z");
        readable(asset);
        when(delivery.preview(asset)).thenReturn(new MediaDeliveryPort.AccessGrant("/api/v1/media/55/content", expiresAt));

        var response = preview(55);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("/api/v1/media/55/content", response.getBody().data().url());
        assertTrue(response.getBody().data().expiresAt().isAfter(Instant.now()));
        assertEquals("no-referrer", response.getHeaders().getFirst("Referrer-Policy"));
        assertEquals("no-store", response.getHeaders().getCacheControl());
    }

    @Test
    void refusesTheAddressOpenedDirectlyUsedElsewhereOrFetchedByAToolBeforeLookingAnythingUp() {
        MockHttpServletRequest typed = request("none", "document", "navigate");
        MockHttpServletRequest otherSite = request("cross-site", "image", "no-cors");
        MockHttpServletRequest tool = new MockHttpServletRequest();
        for (MockHttpServletRequest refused : List.of(typed, otherSite, tool)) {
            var response = controller.content(55, "inline", null, null, refused, new MockHttpServletResponse());
            assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        }
        verifyNoInteractions(assets, access, delivery);
    }

    @Test
    void browsersWithoutFetchMetadataPassWithTheSiteAsReferrer() {
        var asset = asset();
        readable(asset);
        var provider = streamingProvider(asset, "0123456789");
        when(providers.require(asset.storageLocationCode())).thenReturn(provider);
        MockHttpServletRequest oldBrowser = new MockHttpServletRequest();
        oldBrowser.addHeader("Referer", SITE + "/gallery/1");
        assertEquals(HttpStatus.OK,
                controller.content(55, "inline", null, null, oldBrowser, new MockHttpServletResponse()).getStatusCode());
        MockHttpServletRequest elsewhere = new MockHttpServletRequest();
        elsewhere.addHeader("Referer", "https://elsewhere.example/");
        assertEquals(HttpStatus.FORBIDDEN,
                controller.content(55, "inline", null, null, elsewhere, new MockHttpServletResponse()).getStatusCode());
    }

    @Test
    void sendsGatewayAssetsToALinkBoundToThisBrowserAndGivesItASessionFirst() {
        MediaAsset asset = gatewayAsset();
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.eqmemory.cn/v2/o/abc?e=1", Instant.parse("2026-07-19T01:00:00Z")));
        MockHttpServletResponse servlet = new MockHttpServletResponse();

        var response = controller.content(55, "inline", null, null, request("same-origin", "image", "no-cors"), servlet);

        assertEquals(HttpStatus.TEMPORARY_REDIRECT, response.getStatusCode());
        assertEquals(URI.create("https://file.eqmemory.cn/v2/o/abc?e=1"), response.getHeaders().getLocation());
        // The session was issued in this response: the redirect is not cached.
        assertEquals("no-store", response.getHeaders().getCacheControl());
        String cookie = servlet.getHeader("Set-Cookie");
        assertNotNull(cookie);
        assertTrue(cookie.startsWith("euframe_media="), cookie);
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("Secure") && cookie.contains("SameSite=Lax")
                && cookie.contains("Path=/"), cookie);
        ArgumentCaptor<BrowserSession> session = ArgumentCaptor.forClass(BrowserSession.class);
        verify(delivery).gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), session.capture(),
                eq(MediaDeliveryPort.Exposure.PUBLIC));
        assertEquals(cookie.substring("euframe_media=".length(), cookie.indexOf(';')), session.getValue().value());
        verifyNoInteractions(providers);
    }

    @Test
    void reusesTheBrowsersSessionWhenItHasOne() {
        MediaAsset asset = gatewayAsset();
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.example.test/v2/o/abc?e=1", Instant.parse("2026-07-19T01:00:00Z")));
        MockHttpServletRequest request = request("same-origin", "video", "no-cors");
        request.setCookies(new Cookie("euframe_media", "too-short"), new Cookie("euframe_media", SESSION));
        MockHttpServletResponse servlet = new MockHttpServletResponse();

        var response = controller.content(55, "inline", "bytes=0-", null, request, servlet);

        assertNull(servlet.getHeader("Set-Cookie"));
        // Anyone may see it: its links live for hours, so the browser may reuse the redirect for an hour.
        assertEquals("max-age=3600, private", response.getHeaders().getCacheControl());
        verify(delivery).gatewayLink(asset, MediaDeliveryPort.Disposition.INLINE, new BrowserSession(SESSION),
                MediaDeliveryPort.Exposure.PUBLIC);
    }

    @Test
    void assetsAGuestMayNotSeeGetShortLinksEvenForTheirOwner() {
        MediaAsset asset = gatewayAsset();
        when(assets.findById(asset.id())).thenReturn(Optional.of(asset));
        // A draft: only its owner (user 9) may see it, a guest may not.
        when(access.isReadableAt(eq(asset.id()), any(ContentRating.class))).thenReturn(false);
        com.eypasoft.euframe.common.security.AuthenticatedAccount owner =
                mock(AuthenticatedAccount.class);
        when(owner.getId()).thenReturn(9L);
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(owner, null, List.of()));
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.example.test/v2/o/abc?e=1", Instant.parse("2026-07-19T00:30:00Z")));
        MockHttpServletRequest request = embedded();
        request.setCookies(new Cookie("euframe_media", SESSION));

        var response = controller.content(55, "inline", null, null, request, new MockHttpServletResponse());

        assertEquals(HttpStatus.TEMPORARY_REDIRECT, response.getStatusCode());
        assertEquals("max-age=600, private", response.getHeaders().getCacheControl());
        verify(delivery).gatewayLink(asset, MediaDeliveryPort.Disposition.INLINE, new BrowserSession(SESSION),
                MediaDeliveryPort.Exposure.RESTRICTED);
    }

    @Test
    void gatewayAssetsAreDownloadedOnlyThroughGrants() {
        MediaAsset asset = gatewayAsset();
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);

        var response = controller.content(55, "attachment", null, null, request("same-origin", "document", "navigate"),
                new MockHttpServletResponse());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(delivery, never()).gatewayLink(any(), any(), any(), any());
    }

    @Test
    void downloadGrantBindsGatewayDownloadsToThisBrowser() {
        MediaAsset asset = gatewayAsset();
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.ATTACHMENT), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.eqmemory.cn/v2/o/abc?d=1", Instant.parse("2026-07-19T01:00:00Z")));
        MockHttpServletResponse servlet = new MockHttpServletResponse();

        var response = download(55, null, new MockHttpServletRequest(), servlet);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://file.eqmemory.cn/v2/o/abc?d=1", response.getBody().data().url());
        assertTrue(servlet.getHeader("Set-Cookie").startsWith("euframe_media="));
        verify(guard).enforce(any(), any());
        verify(delivery, never()).directRead(any(), any());
    }

    @Test
    void downloadGrantKeepsOtherLocationsOnTheirOwnDownloads() {
        MediaAsset asset = asset();
        readable(asset);
        when(delivery.directRead(asset, MediaDeliveryPort.Disposition.ATTACHMENT)).thenReturn(Optional.of(new MediaDeliveryPort.AccessGrant(
                "https://download.example.test/attach", Instant.parse("2026-07-19T01:00:00Z"))));
        MockHttpServletResponse servlet = new MockHttpServletResponse();

        var response = download(55, null, new MockHttpServletRequest(), servlet);

        assertEquals("https://download.example.test/attach", response.getBody().data().url());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertNull(servlet.getHeader("Set-Cookie"), "no media session without the gateway");
        verify(guard).enforce(any(), any());
    }

    @Test
    void missingPhysicalObjectReturns404BeforeSelectingABinaryResponse() {
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        var descriptor = mock(ProviderDescriptor.class);
        when(provider.describe()).thenReturn(descriptor);
        when(descriptor.supports(StorageCapability.LOCAL_BYTES)).thenReturn(true);

        readable(asset());
        when(providers.require("local")).thenReturn(provider);
        when(provider.headObject(any())).thenReturn(Optional.empty());

        var response = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse());

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertNull(response.getHeaders().getContentType());
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void streamsAuthorizedSingleRangeThroughControlledEndpoint() throws Exception {
        MediaAsset asset = asset();
        ObjectStorageProvider provider = streamingProvider(asset, "0123456789");
        readable(asset);
        when(providers.require("local")).thenReturn(provider);

        var response = controller.content(55, "inline", "bytes=2-5", null, embedded(), new MockHttpServletResponse());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);

        assertEquals(HttpStatus.PARTIAL_CONTENT, response.getStatusCode());
        assertEquals("bytes 2-5/10", response.getHeaders().getFirst("Content-Range"));
        assertEquals("2345", output.toString(java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    void seeksThroughTheProviderInsteadOfReadingGigabytesBeforeARequestedTail() throws Exception {
        MediaAsset asset = asset();
        ObjectStorageProvider provider = streamingProvider(asset, "unused");
        ProviderDescriptor descriptor = mock(ProviderDescriptor.class);
        when(provider.describe()).thenReturn(descriptor);
        when(descriptor.supports(StorageCapability.RANGE_READ)).thenReturn(true);
        when(descriptor.supports(StorageCapability.LOCAL_BYTES)).thenReturn(true);
        long size = 5L * 1024 * 1024 * 1024;
        ObjectStat stat = new ObjectStat(size, "video/mp4", "etag", null);
        when(provider.headObject(any())).thenReturn(Optional.of(stat));
        when(provider.openObjectRange(any(), any())).thenReturn(new ByteArrayInputStream(new byte[]{7, 8, 9}));
        readable(asset);
        when(providers.require("local")).thenReturn(provider);

        var response = controller.content(55, "inline", "bytes=-3", null, embedded(), new MockHttpServletResponse());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);

        assertEquals(HttpStatus.PARTIAL_CONTENT, response.getStatusCode());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[]{7, 8, 9}, output.toByteArray());
        verify(provider).openObjectRange(new StorageObjectRef(asset.storageKey(), asset.providerObjectId()),
                new ObjectReadRange(size - 3, 3, stat));
        verify(provider, never()).openObjectForInspection(any());
    }

    @Test
    void concealsUnpublishedAssetFromAnonymousRequest() {
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        when(access.isReadableAt(eq(55L), any(ContentRating.class))).thenReturn(false);

        var response = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse());

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verify(access).isReadableAt(eq(55L), any(ContentRating.class));
    }

    @Test
    void redirectsOutsideHotlinksWithoutResolvingAStorageProvider() {
        var asset = legacyAsset("https://legacy.example.test/covers/6907.jpg");
        readable(asset);
        when(delivery.directRead(asset, MediaDeliveryPort.Disposition.INLINE)).thenReturn(Optional.of(
                new MediaDeliveryPort.AccessGrant(asset.storageKey(), Instant.now().plusSeconds(300))));

        var response = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse());

        assertEquals(HttpStatus.TEMPORARY_REDIRECT, response.getStatusCode());
        assertEquals(URI.create("https://legacy.example.test/covers/6907.jpg"), response.getHeaders().getLocation());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verifyNoInteractions(providers);
        verify(delivery, never()).gatewayLink(any(), any(), any(), any());
    }

    @Test
    void servesBytesWithContentAddressedEntityTag() {
        MediaAsset asset = asset();
        ObjectStorageProvider provider = streamingProvider(asset, "0123456789");
        readable(asset);
        when(providers.require("local")).thenReturn(provider);

        var response = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("\"s" + "a".repeat(64) + "-i\"", response.getHeaders().getETag());
        assertEquals("no-cache, must-revalidate, private", response.getHeaders().getCacheControl());
    }

    @Test
    void answersMatchingConditionalRequestWithoutTouchingStorage() {
        readable(asset());

        var response = controller.content(55, "inline", null, "W/\"s" + "a".repeat(64) + "-i\", \"other\"",
                embedded(), new MockHttpServletResponse());

        assertEquals(HttpStatus.NOT_MODIFIED, response.getStatusCode());
        // 304 不读存储，但**必须**已经过鉴权——ETag 不能短路授权。
        verify(access).isReadableAt(eq(55L), any(ContentRating.class));
        verifyNoInteractions(providers);
    }

    @Test
    void refusesConditionalShortCircuitForUnauthorizedAsset() {
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        when(access.isReadableAt(eq(55L), any(ContentRating.class))).thenReturn(false);

        var response = controller.content(55, "inline", null, "\"s" + "a".repeat(64) + "-i\"", embedded(), new MockHttpServletResponse());

        // 带着正确 ETag 也拿不到 304，只能是 404：条件请求不是绕过鉴权的后门。
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }

    @Test
    void distinguishesInlineAndAttachmentRepresentationsInEntityTag() {
        var asset = asset();
        readable(asset);
        var provider = streamingProvider(asset, "0123456789");
        when(providers.require(asset.storageLocationCode())).thenReturn(provider);
        MockHttpServletRequest navigation = request("same-origin", "document", "navigate");
        navigation.setCookies(new Cookie("euframe_media", SESSION));
        navigation.addParameter("ticket", "T".repeat(43));
        when(downloadTickets.consume(eq(55L), any(), eq("T".repeat(43)))).thenReturn(true);

        String inlineTag = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse()).getHeaders().getETag();
        String attachmentTag = controller.content(55, "attachment", null, null, navigation, new MockHttpServletResponse()).getHeaders().getETag();

        assertEquals("\"s" + "a".repeat(64) + "-i\"", inlineTag);
        assertEquals("\"s" + "a".repeat(64) + "-a\"", attachmentTag);
        // 用 inline 的 ETag 请求 attachment 表示，不能命中 304。
        assertEquals(HttpStatus.OK,
                controller.content(55, "attachment", null, inlineTag, navigation, new MockHttpServletResponse()).getStatusCode());
    }

    @Test
    void localDownloadCannotBeStartedByChangingThePreviewDisposition() {
        readable(asset());
        var request = request("same-origin", "document", "navigate");
        request.setCookies(new Cookie("euframe_media", SESSION));
        var response = controller.content(55, "attachment", null, null, request, new MockHttpServletResponse());
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(providers);
    }

    @Test
    void aDownloadRequestCannotUseAnotherWorksPermissionForItsArticleContext() {
        readable(asset());
        when(access.isDownloadableBy(55, ContentRating.GENERAL, null, 678L)).thenReturn(false);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> download(55, 678L, new MockHttpServletRequest(), new MockHttpServletResponse())).getStatus());
        var navigation = request("same-origin", "document", "navigate");
        navigation.addParameter("articleId", "678");
        assertEquals(HttpStatus.NOT_FOUND,
                controller.content(55, "attachment", null, null, navigation, new MockHttpServletResponse()).getStatusCode());
        verifyNoInteractions(delivery, downloadTickets, providers);
    }

    @Test
    void localDownloadGrantContainsASessionBoundTicketIssuedAfterTheRateGuard() {
        MediaAsset asset = asset();
        readable(asset);
        when(delivery.directRead(asset, MediaDeliveryPort.Disposition.ATTACHMENT)).thenReturn(Optional.empty());
        Instant expires = Instant.parse("2026-10-18T12:00:00Z");
        when(downloadTickets.issue(eq(55L), any())).thenReturn(new MediaDownloadTickets.Grant("unique-ticket", expires));
        var response = download(55, null, new MockHttpServletRequest(), new MockHttpServletResponse());
        assertEquals("/api/v1/media/55/content?disposition=attachment&ticket=unique-ticket",
                response.getBody().data().url());
        assertEquals(expires, response.getBody().data().expiresAt());
        var order = org.mockito.Mockito.inOrder(guard, downloadTickets);
        order.verify(guard).enforce(any(), any());
        order.verify(downloadTickets).issue(eq(55L), any());
    }

    @Test
    void archivesCannotBeDownloadedUsingAnInlineGrant() {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        readable(new MediaAsset(55, 9, "r2-legacy", "wordpress", "uploads/game.zip", null, "game.zip",
                MediaKind.ARCHIVE, "application/zip", 100, "a".repeat(64), null, null, null,
                MediaAssetStatus.READY, Map.of(), now, now, 0));
        assertEquals(403, assertThrows(BusinessException.class,
                () -> preview(55)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN,
                controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse()).getStatusCode());
        verifyNoInteractions(delivery, providers);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "text/plain; charset=UTF-8", "text/vtt", "application/x-subrip", "text/x-ssa"})
    void servesAuthorizedTextTracksInline(String mimeType) throws Exception {
        MediaAsset asset = textAsset(mimeType);
        String content = "[Script Info]\nTitle: subtitle\n";
        readable(asset);
        ObjectStorageProvider provider = streamingProvider(asset, content);
        when(providers.require("local")).thenReturn(provider);
        when(delivery.preview(asset)).thenReturn(new MediaDeliveryPort.AccessGrant(
                "/api/v1/media/55/content", Instant.now().plusSeconds(300)));

        assertEquals(HttpStatus.OK, preview(55).getStatusCode());
        var response = controller.content(55, "inline", null, null,
                request("same-origin", "empty", "cors"), new MockHttpServletResponse());
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(MediaType.parseMediaType(mimeType), response.getHeaders().getContentType());
        assertTrue(response.getHeaders().getContentDisposition().isInline());
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        assertEquals(content, output.toString(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void sendsLegacyPlainTextSubtitlesThroughTheAuthorizedGateway() {
        MediaAsset asset = textAsset("text/plain");
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.example.test/subtitle", Instant.now().plusSeconds(300)));

        var response = controller.content(55, "inline", null, null,
                request("same-origin", "empty", "cors"), new MockHttpServletResponse());

        assertEquals(HttpStatus.TEMPORARY_REDIRECT, response.getStatusCode());
        assertEquals(URI.create("https://file.example.test/subtitle"), response.getHeaders().getLocation());
        verifyNoInteractions(providers);
    }

    @Test
    void textTrackSupportDoesNotBypassAssetVisibility() {
        when(assets.findById(55)).thenReturn(Optional.of(textAsset("text/plain")));
        when(access.isReadableAt(eq(55L), any(ContentRating.class))).thenReturn(false);

        assertEquals(404, assertThrows(BusinessException.class,
                () -> preview(55)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, controller.content(55, "inline", null, null,
                request("same-origin", "empty", "cors"), new MockHttpServletResponse()).getStatusCode());
        verifyNoInteractions(delivery, providers);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "text/html; charset=UTF-8", "image/svg+xml; charset=UTF-8",
            "application/javascript", "application/octet-stream", "invalid"})
    void refusesActiveDocumentsAndUnknownTypesAsInlineText(String mimeType) {
        readable(textAsset(mimeType));
        assertEquals(403, assertThrows(BusinessException.class,
                () -> preview(55)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, controller.content(55, "inline", null, null,
                request("same-origin", "empty", "cors"), new MockHttpServletResponse()).getStatusCode());
        verifyNoInteractions(delivery, providers);
    }

    @Test
    void skipsConditionalHandlingForRangeRequests() throws Exception {
        MediaAsset asset = asset();
        ObjectStorageProvider provider = streamingProvider(asset, "0123456789");
        readable(asset);
        when(providers.require("local")).thenReturn(provider);

        // 播放器拖动时会同时带 Range 与 If-None-Match；206 的表示是"某一段"，
        // 用完整表示的 ETag 判定会错误地回 304，导致视频卡住。
        var response = controller.content(55, "inline", "bytes=2-5", "\"s" + "a".repeat(64) + "-i\"",
                request("same-origin", "video", "no-cors"), new MockHttpServletResponse());

        assertEquals(HttpStatus.PARTIAL_CONTENT, response.getStatusCode());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        assertEquals("2345", output.toString(java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    void rejectsUnsafeLegacyRemoteContentUrl() {
        var asset = legacyAsset("file:///etc/passwd");
        readable(asset);
        when(delivery.directRead(asset, MediaDeliveryPort.Disposition.INLINE)).thenReturn(Optional.of(
                new MediaDeliveryPort.AccessGrant(asset.storageKey(), Instant.now().plusSeconds(300))));

        org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse()));
        verifyNoInteractions(providers);
    }

    /**
     * 迁入资产的 sha256 都是 64 个 0（迁移时无法为远程 URL 算摘要）。
     * 直接把它当 ETag 会得到一个恒等的假验证器，所以占位摘要必须回退到 id + updated_at。
     */
    @Test
    void fallsBackToRowIdentityWhenContentDigestIsAMigrationPlaceholder() {
        Instant updatedAt = Instant.parse("2026-07-19T00:00:00Z");
        when(assets.findById(55)).thenReturn(Optional.of(placeholderDigestAsset(55, updatedAt)));
        when(assets.findById(56)).thenReturn(Optional.of(placeholderDigestAsset(56, updatedAt)));
        when(access.isReadableAt(any(Long.class), any(ContentRating.class))).thenReturn(true);

        var provider = streamingProvider(placeholderDigestAsset(55, updatedAt), "0123456789");
        when(providers.require("local")).thenReturn(provider);
        when(provider.headObject(any())).thenReturn(Optional.of(new ObjectStat(10L, "video/mp4", null, null)));
        String first = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse()).getHeaders().getETag();
        String second = controller.content(56, "inline", null, null, embedded(), new MockHttpServletResponse()).getHeaders().getETag();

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
        when(assets.findById(55)).thenReturn(Optional.of(asset()));
        // 挂在 ADULT 文章下的资产：对 GENERAL 上限的查看者，reader 判为不可读
        when(access.isReadableAt(eq(55L), eq(ContentRating.GENERAL))).thenReturn(false);

        var response = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse());

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verify(access).isReadableAt(eq(55L), eq(ContentRating.GENERAL));
        verifyNoInteractions(providers, delivery);
    }

    @Test
    void missingDigestUsesAssetIdentityAndVersionForConditionalReads() {
        Instant updatedAt = Instant.parse("2026-07-19T00:00:00Z");
        readable(missingDigestAsset(55, 1, updatedAt));
        readable(missingDigestAsset(56, 1, updatedAt));
        var provider = streamingProvider(missingDigestAsset(55, 1, updatedAt), "0123456789");
        when(providers.require("local")).thenReturn(provider);
        when(provider.headObject(any())).thenReturn(Optional.of(new ObjectStat(10L, "video/mp4", null, null)));
        String first = controller.content(55, "inline", null, null, embedded(), new MockHttpServletResponse()).getHeaders().getETag();
        String second = controller.content(56, "inline", null, null, embedded(), new MockHttpServletResponse()).getHeaders().getETag();
        assertNotEquals(first, second);
        MockHttpServletRequest conditional = embedded();
        conditional.addHeader("If-None-Match", first);
        var unchanged = controller.content(55, "inline", null, first, conditional, new MockHttpServletResponse());
        assertEquals(HttpStatus.NOT_MODIFIED, unchanged.getStatusCode());

        readable(missingDigestAsset(55, 2, updatedAt));
        var changed = controller.content(55, "inline", null, first, conditional, new MockHttpServletResponse());
        assertNotEquals(HttpStatus.NOT_MODIFIED, changed.getStatusCode());
        assertNotEquals(first, changed.getHeaders().getETag());
    }

    @Test
    void publiclyReadableGatewayAssetSkipsAccessReaderForBothContentAndGrant() {
        MediaAsset asset = publicGatewayAsset();
        when(assets.findById(asset.id())).thenReturn(Optional.of(asset));
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), eq(MediaDeliveryPort.Exposure.PUBLIC)))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.example.test/v2/o/pub?e=1", Instant.parse("2026-07-19T01:00:00Z")));

        MockHttpServletRequest contentReq = embedded();
        contentReq.setCookies(new Cookie("euframe_media", SESSION));
        var contentResp = controller.content(55, "inline", null, null, contentReq, new MockHttpServletResponse());
        assertEquals(HttpStatus.TEMPORARY_REDIRECT, contentResp.getStatusCode());
        assertEquals("max-age=3600, private", contentResp.getHeaders().getCacheControl());

        var grantResp = preview(55);
        assertEquals(HttpStatus.OK, grantResp.getStatusCode());
        assertEquals("https://file.example.test/v2/o/pub?e=1", grantResp.getBody().data().url());

        verifyNoInteractions(access);
    }

    @Test
    void nonPublicGatewayAssetInvokesAccessReaderOncePerRequestForContentAndGrant() {
        MediaAsset asset = gatewayAsset();
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), eq(MediaDeliveryPort.Exposure.PUBLIC)))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.example.test/v2/o/pub?e=1", Instant.parse("2026-07-19T01:00:00Z")));

        MockHttpServletRequest contentReq = embedded();
        contentReq.setCookies(new Cookie("euframe_media", SESSION));
        var contentResp = controller.content(55, "inline", null, null, contentReq, new MockHttpServletResponse());
        assertEquals(HttpStatus.TEMPORARY_REDIRECT, contentResp.getStatusCode());
        assertEquals("max-age=3600, private", contentResp.getHeaders().getCacheControl());
        verify(access, org.mockito.Mockito.times(1)).isReadableAt(eq(55L), any(ContentRating.class));

        org.mockito.Mockito.clearInvocations(access);
        var grantResp = preview(55);
        assertEquals(HttpStatus.OK, grantResp.getStatusCode());
        verify(access, org.mockito.Mockito.times(1)).isReadableAt(eq(55L), any(ContentRating.class));
    }

    @Test
    void authenticatedMemberGatewayRequestsComputeExposureInOneVisibilityPass() {
        MediaAsset asset = gatewayAsset();
        when(assets.findById(asset.id())).thenReturn(Optional.of(asset));
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.example.test/v2/o/x?e=1", Instant.parse("2026-07-19T01:00:00Z")));

        var visibility = mock(com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort.class);
        var downloads = mock(com.eypasoft.euframe.content.application.port.out.ContentDownloadReader.class);
        var bodyPolicy = new com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy();
        var bodyAccess = new com.eypasoft.euframe.content.application.query.ContentBodyAccessService(
                bodyPolicy, (articleId, userId) -> false, userId -> Optional.of(ContentRating.ADULT));
        var articles = mock(com.eypasoft.euframe.content.application.port.out.ArticleAccessReader.class);
        var accounts = mock(com.eypasoft.euframe.user.api.IdentityAccountDirectory.class);
        var accountView = mock(com.eypasoft.euframe.user.api.IdentityAccountView.class);
        when(accountView.id()).thenReturn(100L);
        when(accountView.role()).thenReturn("USER");
        when(accountView.active()).thenReturn(true);
        GetViewerContentRatingUseCase ratingPolicy = viewer -> viewer == null ? ContentRating.TEEN : ContentRating.ADULT;
        when(accounts.findById(100L)).thenReturn(Optional.of(accountView));
        var contentPolicy = new com.eypasoft.euframe.content.application.query.ContentAccessPolicy(
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS, accounts, ratingPolicy, articles);
        var realAccess = new com.eypasoft.euframe.content.application.query.MediaAssetAccessService(
                visibility, bodyPolicy, bodyAccess, downloads, contentPolicy);
        var authService = new MediaAssetAuthorizationService(assets, realAccess, ratingPolicy);
        var realContentController = new MediaAssetContentController(
                authService, providers, delivery, new MediaSessionCookies(true, Optional::empty),
                new MediaRequestPolicy(List.of(SITE)), downloadTickets);
        var realGrantController = new MediaAccessGrantController(
                authService, delivery, guard, new ClientIpResolver("127.0.0.1,::1"),
                new MediaSessionCookies(true, Optional::empty), downloadTickets, mock(JwtUtil.class));

        AuthenticatedAccount member = mock(AuthenticatedAccount.class);
        when(member.getId()).thenReturn(100L);
        when(member.getRole()).thenReturn("USER");
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(member, null, List.of()));

        // 1. commerce.order_line (viewer-scoped) -> RESTRICTED, 1 visibility query
        when(visibility.readableReferences(55L, ContentRating.ADULT, 100L)).thenReturn(List.of(
                new com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort.Reference(0, 0, true, null, true)));
        assertSinglePassGatewayExposure(realContentController, realGrantController, member, visibility, asset,
                MediaDeliveryPort.Exposure.RESTRICTED, "max-age=600, private");

        // 2. MEMBERS_ONLY article -> RESTRICTED, 1 visibility query
        when(articles.findPublished(List.of(101L))).thenReturn(Map.of(101L,
                new com.eypasoft.euframe.content.application.port.out.ArticleAccessReader.Subject(
                        9L, com.eypasoft.euframe.content.api.model.ArticleType.GALLERY,
                        com.eypasoft.euframe.content.api.model.ArticleVisibility.MEMBERS_ONLY, ContentRating.GENERAL)));
        when(visibility.readableReferences(55L, ContentRating.ADULT, 100L)).thenReturn(List.of(
                new com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort.Reference(101L, 9L, true, null, true)));
        assertSinglePassGatewayExposure(realContentController, realGrantController, member, visibility, asset,
                MediaDeliveryPort.Exposure.RESTRICTED, "max-age=600, private");

        // 3. ADULT-only PUBLIC article -> RESTRICTED, 1 visibility query
        when(articles.findPublished(List.of(102L))).thenReturn(Map.of(102L,
                new com.eypasoft.euframe.content.application.port.out.ArticleAccessReader.Subject(
                        9L, com.eypasoft.euframe.content.api.model.ArticleType.GALLERY,
                        com.eypasoft.euframe.content.api.model.ArticleVisibility.PUBLIC, ContentRating.ADULT)));
        when(visibility.readableReferences(55L, ContentRating.ADULT, 100L)).thenReturn(List.of(
                new com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort.Reference(102L, 9L, true, null, false)));
        assertSinglePassGatewayExposure(realContentController, realGrantController, member, visibility, asset,
                MediaDeliveryPort.Exposure.RESTRICTED, "max-age=600, private");

        // 4. Hidden-block (data-hide="signin") on PUBLIC GENERAL article -> RESTRICTED, 1 visibility query
        when(articles.findPublished(List.of(103L))).thenReturn(Map.of(103L,
                new com.eypasoft.euframe.content.application.port.out.ArticleAccessReader.Subject(
                        9L, com.eypasoft.euframe.content.api.model.ArticleType.GALLERY,
                        com.eypasoft.euframe.content.api.model.ArticleVisibility.PUBLIC, ContentRating.GENERAL)));
        when(visibility.readableReferences(55L, ContentRating.ADULT, 100L)).thenReturn(List.of(
                new com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort.Reference(
                        103L, 9L, false, "<div data-hide='signin'><img src='/api/v1/media/55/content'></div>", false)));
        assertSinglePassGatewayExposure(realContentController, realGrantController, member, visibility, asset,
                MediaDeliveryPort.Exposure.RESTRICTED, "max-age=600, private");

        // 5. Published PUBLIC GENERAL article -> PUBLIC, 1 visibility query
        when(articles.findPublished(List.of(104L))).thenReturn(Map.of(104L,
                new com.eypasoft.euframe.content.application.port.out.ArticleAccessReader.Subject(
                        9L, com.eypasoft.euframe.content.api.model.ArticleType.GALLERY,
                        com.eypasoft.euframe.content.api.model.ArticleVisibility.PUBLIC, ContentRating.GENERAL)));
        when(visibility.readableReferences(55L, ContentRating.ADULT, 100L)).thenReturn(List.of(
                new com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort.Reference(104L, 9L, true, null, false)));
        assertSinglePassGatewayExposure(realContentController, realGrantController, member, visibility, asset,
                MediaDeliveryPort.Exposure.PUBLIC, "max-age=3600, private");
    }

    private void assertSinglePassGatewayExposure(
            MediaAssetContentController contentController,
            MediaAccessGrantController grantController,
            AuthenticatedAccount member,
            com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort visibility,
            MediaAsset asset,
            MediaDeliveryPort.Exposure expectedExposure,
            String expectedCacheControl) {
        long memberId = member.getId();
        org.mockito.Mockito.clearInvocations(visibility, delivery);
        MockHttpServletRequest req = embedded();
        req.setCookies(new Cookie("euframe_media", SESSION));
        var contentResp = contentController.content(asset.id(), "inline", null, null, req, new MockHttpServletResponse());
        assertEquals(HttpStatus.TEMPORARY_REDIRECT, contentResp.getStatusCode());
        assertEquals(expectedCacheControl, contentResp.getHeaders().getCacheControl());
        verify(delivery).gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE),
                eq(new BrowserSession(SESSION)), eq(expectedExposure));
        verify(visibility, org.mockito.Mockito.times(1)).readableReferences(eq(asset.id()), any(), eq(memberId));

        org.mockito.Mockito.clearInvocations(visibility, delivery);
        var grantResp = grantController.issue(asset.id(),
                new MediaAccessGrantController.Request(MediaAccessGrantController.Purpose.PREVIEW, null),
                member, new MockHttpServletRequest(), new MockHttpServletResponse());
        assertEquals(HttpStatus.OK, grantResp.getStatusCode());
        verify(delivery).gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), eq(expectedExposure));
        verify(visibility, org.mockito.Mockito.times(1)).readableReferences(eq(asset.id()), any(), eq(memberId));
    }

    @Test
    void gatewayContentRequestEvaluatesGatewayDeliveryAndCookieDomainOncePerRequest() {
        MediaAsset asset = gatewayAsset();
        readable(asset);
        when(delivery.deliversThroughGateway(asset)).thenReturn(true);
        when(delivery.sessionCookieDomain()).thenReturn(Optional.of("eqmemory.cn"));
        when(delivery.gatewayLink(eq(asset), eq(MediaDeliveryPort.Disposition.INLINE), any(), any()))
                .thenReturn(new MediaDeliveryPort.AccessGrant("https://file.eqmemory.cn/v2/o/abc?e=1", Instant.parse("2026-07-19T01:00:00Z")));
        MockHttpServletRequest request = request("same-origin", "image", "no-cors");
        request.setCookies(new Cookie("euframe_media", SESSION));

        var response = controller.content(55, "inline", null, null, request, new MockHttpServletResponse());

        assertEquals(HttpStatus.TEMPORARY_REDIRECT, response.getStatusCode());
        verify(delivery, org.mockito.Mockito.times(1)).deliversThroughGateway(asset);
        verify(delivery, org.mockito.Mockito.times(1)).sessionCookieDomain();
    }

    @Test
    void nativeTicketLocalContentResolvesStorageProviderOncePerRequest() throws Exception {
        MediaAsset asset = asset();
        ObjectStorageProvider provider = streamingProvider(asset, "0123456789");
        readable(asset);
        when(providers.require("local")).thenReturn(provider);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(com.eypasoft.euframe.common.security.MediaTicketContext.REQUEST_ATTRIBUTE,
                new com.eypasoft.euframe.common.security.MediaTicketContext(55L, "inline", null));

        var response = controller.content(55, "inline", null, null, request, new MockHttpServletResponse());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);
        assertEquals("0123456789", output.toString(java.nio.charset.StandardCharsets.US_ASCII));
        verify(providers, org.mockito.Mockito.times(1)).require("local");
    }

    private MediaAsset publicGatewayAsset() {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                55, 9, "r2-legacy", "wordpress", "uploads/2023/10/public-avatar.jpg", null, "public-avatar.jpg",
                MediaKind.IMAGE, "image/jpeg", 0, "0".repeat(64), null, null, null,
                MediaAssetStatus.READY, Map.of(), now, now, 0, true
        );
    }

    private MediaAsset missingDigestAsset(long id, long version, Instant updatedAt) {
        return new MediaAsset(id, 9, "local", "", "media/" + id, null,
                "video.mp4", MediaKind.VIDEO, "video/mp4", 5L * 1024 * 1024 * 1024, null, null, null, null,
                MediaAssetStatus.READY, Map.of(), updatedAt, updatedAt, version);
    }

    private void readable(MediaAsset asset) {
        when(assets.findById(asset.id())).thenReturn(Optional.of(asset));
        when(access.isReadableAt(eq(asset.id()), any(ContentRating.class))).thenReturn(true);
    }

    private ObjectStorageProvider streamingProvider(MediaAsset asset, String text) {
        byte[] content = text.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        StorageObjectRef object = new StorageObjectRef(asset.storageKey(), asset.providerObjectId());
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        var descriptor = mock(ProviderDescriptor.class);
        when(descriptor.supports(StorageCapability.LOCAL_BYTES)).thenReturn(true);
        when(provider.describe()).thenReturn(descriptor);
        when(provider.headObject(object)).thenReturn(Optional.of(new ObjectStat(content.length, "video/mp4", null, null)));
        when(provider.openObjectForInspection(object)).thenReturn(new ByteArrayInputStream(content));
        return provider;
    }

    /** What a browser sends when a page of the site embeds the file. */
    private static MockHttpServletRequest embedded() {
        return request("same-origin", "image", "no-cors");
    }

    private static MockHttpServletRequest request(String site, String destination, String mode) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Sec-Fetch-Site", site);
        request.addHeader("Sec-Fetch-Dest", destination);
        request.addHeader("Sec-Fetch-Mode", mode);
        return request;
    }

    /** 未登录场景的解析结果固定为 GENERAL（本测试类不铺 SecurityContext）。 */
    private static GetViewerContentRatingUseCase viewerRatings() {
        return viewer -> ContentRating.GENERAL;
    }

    private MediaAsset placeholderDigestAsset(long id, Instant updatedAt) {
        return new MediaAsset(
                id, 9, "local", "", "a/" + id + ".jpg", null, "cover.jpg",
                MediaKind.IMAGE, "image/jpeg", 100, "0".repeat(64), null, null, null,
                MediaAssetStatus.READY, Map.of(), Instant.parse("2026-07-18T00:00:00Z"), updatedAt, 0
        );
    }

    private MediaAsset asset() {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                55, 9, "local", "0", "content/9/video.mp4", "123456", "video.mp4",
                MediaKind.VIDEO, "video/mp4", 100, "a".repeat(64), null, null, 1_000L,
                MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }

    private MediaAsset gatewayAsset() {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                55, 9, "r2-legacy", "wordpress", "uploads/2023/10/cover.jpg", null, "cover.jpg",
                MediaKind.IMAGE, "image/jpeg", 0, "0".repeat(64), null, null, null,
                MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }

    private MediaAsset textAsset(String mimeType) {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(55, 9, "local", "0", "content/9/subtitle.ass", null, "subtitle.ass",
                MediaKind.SUBTITLE, mimeType, 0, "0".repeat(64), null, null, null,
                MediaAssetStatus.READY, Map.of(), now, now, 0);
    }

    private MediaAsset legacyAsset(String url) {
        Instant now = Instant.parse("2026-07-19T00:00:00Z");
        return new MediaAsset(
                55, 9, "legacy-remote", "", url, null, "cover.jpg",
                MediaKind.IMAGE, "image/jpeg", 100, "a".repeat(64), null, null, 1_000L,
                MediaAssetStatus.READY, Map.of(), now, now, 0
        );
    }
}
