package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/content/media-assets")
public class MediaAssetContentController {

    private static final Pattern SINGLE_RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");
    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    /**
     * 媒体字节的缓存策略。
     *
     * <p>此前是 {@code no-store}：浏览器完全不缓存，于是每次翻页、每次滚回去都要重新拉，
     * 每一拉都要跑一遍资产鉴权查询。图集平均 30 张图、最多 101 张，这个代价是成倍的。</p>
     *
     * <p>现在改为 {@code private, no-cache, must-revalidate} + 基于 sha256 的强 ETag：</p>
     * <ul>
     *   <li>{@code private} —— 只允许浏览器自己缓存，禁止 CDN / 反向代理留存。
     *       媒体的可见性依赖文章状态，共享缓存持有它等于绕过鉴权。</li>
     *   <li>{@code no-cache} requires the browser to revalidate with the current authentication cookie before reuse.
     *       This prevents a revoked pass or a logout from reusing a previously authorized browser cache entry;
     *       the ETag still avoids retransmitting unchanged media bytes.</li>
     *   <li>ETag 用 sha256 —— 内容寻址，天然是强验证器。附带 disposition，
     *       因为 inline / attachment 会改变 Content-Type 与 Content-Disposition，
     *       属于同一资源的两个不同表示。</li>
     * </ul>
     *
     * <p>注意 304 只可能在 {@link #readableAsset} 通过之后返回，鉴权不会被 ETag 短路。</p>
     */
    private static final CacheControl MEDIA_CACHE =
            CacheControl.noCache().cachePrivate().mustRevalidate();
    /**
     * A gateway redirect may be reused by the same browser for a while: the link it points to is bound to
     * that browser and outlives it (ConfiguredMediaDeliveryAdapter: at least 6 hours for what anyone may
     * see, 20 minutes otherwise). Restricted assets keep it short so a revoked pass takes effect soon.
     */
    private static final CacheControl PUBLIC_REDIRECT_CACHE =
            CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate();
    private static final CacheControl RESTRICTED_REDIRECT_CACHE =
            CacheControl.maxAge(java.time.Duration.ofMinutes(10)).cachePrivate();

    private static final Logger log = LoggerFactory.getLogger(MediaAssetContentController.class);

    private final MediaAssetReader assets;
    private final MediaAssetAccessReader accessReader;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final ObjectStorageProviderRegistry storageProviders;
    private final MediaDeliveryPort delivery;
    private final ClientIpResolver clientIpResolver;
    private final DownloadRateGuard downloadGuard;
    private final MediaSessionCookies sessions;
    private final MediaRequestPolicy requestPolicy;
    private final MediaDownloadTickets downloadTickets;

    public MediaAssetContentController(
            MediaAssetReader assets,
            MediaAssetAccessReader accessReader,
            GetViewerContentRatingUseCase viewerRatings,
            ObjectStorageProviderRegistry storageProviders,
            MediaDeliveryPort delivery,
            ClientIpResolver clientIpResolver,
            DownloadRateGuard downloadGuard,
            MediaSessionCookies sessions,
            MediaRequestPolicy requestPolicy,
            MediaDownloadTickets downloadTickets
    ) {
        this.assets = assets;
        this.accessReader = accessReader;
        this.viewerRatings = viewerRatings;
        this.storageProviders = storageProviders;
        this.delivery = delivery;
        this.clientIpResolver = clientIpResolver;
        this.downloadGuard = downloadGuard;
        this.sessions = sessions;
        this.requestPolicy = requestPolicy;
        this.downloadTickets = downloadTickets;
    }

    /** The address a page may embed for this asset (the editor previews uploads with it). Downloads use download-url. */
    @GetMapping("/{assetId}/access-url")
    public ResponseEntity<com.eypasoft.euframe.common.response.Result<AccessUrlResponse>> accessUrl(@PathVariable long assetId) {
        MediaAsset asset = readableAsset(assetId);
        if (asset == null) return ResponseEntity.notFound().build();
        if (!inlineSafeMimeType(asset.mimeType(), MediaDeliveryPort.Disposition.INLINE)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        MediaDeliveryPort.AccessGrant grant = delivery.preview(asset);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(com.eypasoft.euframe.common.response.Result.success(new AccessUrlResponse(grant.url(), grant.expiresAt())));
    }

    /**
     * 签发附件下载地址，并叠加下载治理：登录要求 + 限流（{@link DownloadRateGuard}，阈值由管理员在
     * download_policy 配置）。授权复用同一份 {@link #readableAsset}。经媒体网关的资产拿到的是只认本浏览器
     * 会话 cookie 的短期链接，转给别人或换个工具都下不了；其余存储位置沿用各自的下载地址。
     * 限流先于授权：既保护授权查询不被刷，也不向未登录者泄露资产是否存在。
     */
    @GetMapping("/{assetId}/download-url")
    public ResponseEntity<com.eypasoft.euframe.common.response.Result<AccessUrlResponse>> downloadUrl(
            @PathVariable long assetId,
            @RequestParam(required = false) Long articleId,
            HttpServletRequest request,
            HttpServletResponse servletResponse
    ) {
        String clientIp = clientIpResolver.resolve(request);
        Long userId = currentUserId();
        downloadGuard.enforce(userId, clientIp);

        MediaAsset asset = readableAsset(assetId, true, articleId);
        if (asset == null) return ResponseEntity.notFound().build();

        MediaDeliveryPort.AccessGrant grant = delivery.deliversThroughGateway(asset)
                ? delivery.gatewayLink(asset, MediaDeliveryPort.Disposition.ATTACHMENT,
                        sessions.ensure(request, servletResponse), MediaDeliveryPort.Exposure.RESTRICTED)
                : delivery.download(asset);
        if (grant.url().equals("/api/content/media-assets/" + asset.id() + "/content?disposition=attachment")) {
            MediaDownloadTickets.Grant ticket = downloadTickets.issue(asset.id(), sessions.ensure(request, servletResponse));
            grant = new MediaDeliveryPort.AccessGrant(grant.url() + "&ticket=" + ticket.ticket()
                    + (articleId == null ? "" : "&articleId=" + articleId), ticket.expiresAt());
        }
        log.info("download granted assetId={} userId={} ip={}", asset.id(), userId, clientIp);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(com.eypasoft.euframe.common.response.Result.success(new AccessUrlResponse(grant.url(), grant.expiresAt())));
    }

    /**
     * 媒体的站内地址，页面、正文与缓存的视图都只放它。每次请求都重新鉴权：
     * 先按 Fetch Metadata 拒掉直接打开、别的网站与下载工具，再判可读性；经媒体网关的资产跳转到
     * 只认本浏览器会话的短期链接，其余由应用直接回字节。
     */
    @GetMapping("/{assetId}/content")
    public ResponseEntity<StreamingResponseBody> content(
            @PathVariable long assetId,
            @RequestParam(defaultValue = "inline") String disposition,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            HttpServletRequest request,
            HttpServletResponse servletResponse
    ) {
        MediaDeliveryPort.Disposition requestedDisposition = parseDisposition(disposition);
        if (!requestPolicy.allows(request, requestedDisposition)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        MediaAsset asset = readableAsset(assetId, requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT,
                requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT ? downloadArticleId(request) : null);
        if (asset == null) return ResponseEntity.notFound().build();

        if (requestedDisposition == MediaDeliveryPort.Disposition.INLINE
                && !inlineSafeMimeType(asset.mimeType(), requestedDisposition)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }

        if (delivery.deliversThroughGateway(asset)) {
            // The gateway serves downloads only through download-url, behind its login and rate limits.
            if (requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
            }
            // A browser without a session gets one here. Its first page can ask for many files at once, each
            // starting a session of its own, and only the cookie it keeps last matches: such a redirect is not cached.
            Optional<MediaDeliveryPort.BrowserSession> existing = sessions.read(request);
            existing.ifPresent(session -> sessions.shareWithGateway(session, servletResponse));
            MediaDeliveryPort.Exposure exposure = exposure(asset);
            MediaDeliveryPort.AccessGrant link = delivery.gatewayLink(asset, MediaDeliveryPort.Disposition.INLINE,
                    existing.orElseGet(() -> sessions.issue(servletResponse)), exposure);
            CacheControl redirectCache = existing.isEmpty() ? CacheControl.noStore()
                    : exposure == MediaDeliveryPort.Exposure.PUBLIC ? PUBLIC_REDIRECT_CACHE : RESTRICTED_REDIRECT_CACHE;
            return ResponseEntity.<StreamingResponseBody>status(HttpStatus.TEMPORARY_REDIRECT)
                    .location(URI.create(link.url()))
                    .cacheControl(redirectCache)
                    .build();
        }

        if (requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT) {
            Optional<MediaDeliveryPort.BrowserSession> session = sessions.read(request);
            if (session.isEmpty() || !downloadTickets.consume(asset.id(), session.get(), request.getParameter("ticket"))) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
            }
        }

        boolean inlineSafe = inlineSafeMimeType(asset.mimeType(), requestedDisposition);
        MediaDeliveryPort.Disposition effectiveDisposition = inlineSafe
                ? requestedDisposition : MediaDeliveryPort.Disposition.ATTACHMENT;
        String etag = entityTag(asset, effectiveDisposition);

        // 条件请求命中：鉴权已在上面通过，这里只是省掉字节传输。
        // Range 请求不走 304——206 的表示是"某一段"，用完整表示的 ETag 判定会给出错误的语义。
        if (rangeHeader == null && matchesEntityTag(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(etag)
                    .cacheControl(MEDIA_CACHE)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header("Referrer-Policy", "no-referrer")
                    .build();
        }

        if (asset.isExternalLink()) {
            // 只剩迁移时就指向第三方网站的外链图（站外地址，本站无从保护），按原地址跳转。
            return ResponseEntity.<StreamingResponseBody>status(HttpStatus.TEMPORARY_REDIRECT)
                    .location(safeLegacyRemoteUri(asset.storageKey()))
                    .eTag(etag)
                    .cacheControl(MEDIA_CACHE)
                    .header("Referrer-Policy", "no-referrer")
                    .build();
        }

        ObjectStorageProvider provider = storageProviders.require(asset.storageLocationCode());
        StorageObjectRef object = new StorageObjectRef(asset.storageKey(), asset.providerObjectId());
        var stat = provider.headObject(object);
        if (stat.isEmpty()) return ResponseEntity.notFound().build();
        long size = stat.get().byteSize();
        if (size <= 0) {
            return ResponseEntity.noContent()
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .cacheControl(CacheControl.noStore())
                    .header("Referrer-Policy", "no-referrer")
                    .build();
        }
        ByteRange range;
        try {
            range = parseRange(rangeHeader, size);
        } catch (UnsatisfiedRangeException exception) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + size)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .cacheControl(CacheControl.noStore())
                    .header("Referrer-Policy", "no-referrer")
                    .build();
        }

        StreamingResponseBody body = output -> {
            boolean nativeRange = range.partial() && provider.describe().supports(StorageCapability.RANGE_READ);
            try (InputStream input = nativeRange
                    ? provider.openObjectRange(object, new ObjectReadRange(range.start(), range.length(), stat.get()))
                    : provider.openObjectForInspection(object)) {
                if (!nativeRange) skipFully(input, range.start());
                copy(input, output, range.length());
            }
        };

        String mimeType = inlineSafe ? asset.mimeType() : MediaType.APPLICATION_OCTET_STREAM_VALUE;
        ResponseEntity.BodyBuilder response = ResponseEntity.status(range.partial()
                        ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK)
                .contentType(safeMediaType(mimeType))
                .contentLength(range.length())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(asset.originalFilename(), effectiveDisposition))
                .eTag(etag)
                .cacheControl(MEDIA_CACHE)
                .header("Referrer-Policy", "no-referrer")
                .header("X-Content-Type-Options", "nosniff");
        if (range.partial()) {
            response.header(HttpHeaders.CONTENT_RANGE,
                    "bytes " + range.start() + "-" + range.end() + "/" + size);
        }
        return response.body(body);
    }

    private MediaAsset readableAsset(long assetId) {
        return readableAsset(assetId, false);
    }

    private static Long downloadArticleId(HttpServletRequest request) {
        String value = request.getParameter("articleId");
        if (value == null) return null;
        try {
            long id = Long.parseLong(value);
            if (id > 0) return id;
        } catch (NumberFormatException ignored) { }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid article ID");
    }

    private MediaAsset readableAsset(long assetId, boolean download) {
        return readableAsset(assetId, download, null);
    }

    private MediaAsset readableAsset(long assetId, boolean download, Long articleId) {
        MediaAsset asset = assets.findById(assetId).orElse(null);
        if (asset == null || asset.status() != MediaAssetStatus.READY || !canRead(asset, download, articleId)) return null;
        return asset;
    }

    /**
     * Whether a guest could see the asset too — the same check as a guest's request, so drafts, rated works
     * and other people's uploads count as restricted even when this viewer may see them.
     */
    private MediaDeliveryPort.Exposure exposure(MediaAsset asset) {
        return accessReader.isReadableAt(asset.id(), viewerRatings.viewerRating(null))
                ? MediaDeliveryPort.Exposure.PUBLIC : MediaDeliveryPort.Exposure.RESTRICTED;
    }

    private boolean canRead(MediaAsset asset, boolean download, Long articleId) {
        Long viewerId = currentUserId();
        // 版主/作者不受分级门禁约束（审核与自查需要）；公开素材（头像、横幅、论坛与商城图）谁都能看；
        // 其余查看者的分级上限由唯一判定入口 GetViewerContentRatingUseCase 给出，
        // 并直接进 SQL——媒体 URL 可猜测，这里是分级门禁最后也是最关键的一道
        return isContentModerator() || (viewerId != null && viewerId == asset.ownerId())
                || (download
                    ? (articleId == null
                        ? accessReader.isDownloadableBy(asset.id(), viewerRatings.viewerRating(currentAccount()), viewerId)
                        : accessReader.isDownloadableBy(asset.id(), viewerRatings.viewerRating(currentAccount()), viewerId, articleId))
                    : accessReader.isReadableBy(asset.id(), viewerRatings.viewerRating(currentAccount()), viewerId));
    }

    private boolean isContentModerator() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return false;
        return authentication.getAuthorities().stream().anyMatch(authority ->
                "ROLE_EDITOR".equals(authority.getAuthority()) || "ROLE_ADMIN".equals(authority.getAuthority()));
    }

    private Long currentUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return null;
        return authentication.getPrincipal() instanceof AuthenticatedUser user ? user.getId() : null;
    }

    private AuthenticatedAccount currentAccount() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return null;
        return authentication.getPrincipal() instanceof AuthenticatedAccount account ? account : null;
    }

    /**
     * 迁移期占位摘要。
     *
     * <p>仅有远程 CDN URL 的 WordPress 迁入资产使用 64 个 0 表示摘要未知。
     * 该值不能区分资源，生成 ETag 时必须回退到资产 ID 和更新时间。</p>
     */
    private static final String PLACEHOLDER_SHA256 = "0".repeat(64);

    /**
     * 强 ETag：内容身份 + 生效的 disposition。
     *
     * <p>内容身份分两种来源：</p>
     * <ul>
     *   <li>真实 sha256（新上传管线是内容寻址的）—— 直接用，天然稳定</li>
     *   <li>{@link #PLACEHOLDER_SHA256} —— 回退到 {@code id + updated_at}。
     *       {@code updated_at} 在资产行任何变动（含 storage_key、status）时都会前进，
     *       而 legacy 资产的跳转目标就是 storage_key，所以这个组合能覆盖住表示的变化。</li>
     * </ul>
     *
     * <p>disposition 必须进 ETag：它决定 Content-Type 与 Content-Disposition，
     * 属同一资源的两个不同表示。否则先请求 inline 再请求 attachment 会拿到带错 header 的副本。</p>
     *
     * <p>两种来源都用固定前缀区分，避免"某个资产的真实 sha256 恰好等于另一个的 id-时间戳串"
     * 这种理论碰撞。</p>
     */
    private static String entityTag(MediaAsset asset, MediaDeliveryPort.Disposition disposition) {
        String identity;
        if (asset.sha256() == null) {
            identity = "m" + asset.id() + "-" + asset.version() + "-" + asset.updatedAt().toEpochMilli();
        } else if (PLACEHOLDER_SHA256.equals(asset.sha256())) {
            identity = "v" + asset.id() + "-" + asset.updatedAt().toEpochMilli();
        } else {
            identity = "s" + asset.sha256();
        }
        return "\"" + identity
                + (disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? "-a" : "-i") + "\"";
    }

    /**
     * 按 RFC 9110 比对 {@code If-None-Match}：支持 {@code *}、逗号分隔列表，
     * 以及弱验证器前缀 {@code W/}（我们只签发强 ETag，但客户端/中间层可能弱化它）。
     */
    private static boolean matchesEntityTag(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) return false;
        String header = ifNoneMatch.trim();
        if ("*".equals(header)) return true;
        for (String candidate : header.split(",")) {
            String normalized = candidate.trim();
            if (normalized.startsWith("W/")) normalized = normalized.substring(2).trim();
            if (normalized.equals(etag)) return true;
        }
        return false;
    }

    private static MediaDeliveryPort.Disposition parseDisposition(String value) {
        return switch (value == null ? "" : value.trim().toLowerCase(Locale.ROOT)) {
            case "inline" -> MediaDeliveryPort.Disposition.INLINE;
            case "attachment" -> MediaDeliveryPort.Disposition.ATTACHMENT;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "disposition must be inline or attachment");
        };
    }

    private static ByteRange parseRange(String header, long size) {
        if (header == null || header.isBlank()) return ByteRange.complete(size);
        Matcher matcher = SINGLE_RANGE.matcher(header.trim());
        if (!matcher.matches() || size <= 0) throw new UnsatisfiedRangeException();
        try {
            String startValue = matcher.group(1);
            String endValue = matcher.group(2);
            if (startValue.isEmpty()) {
                if (endValue.isEmpty()) throw new UnsatisfiedRangeException();
                long suffixLength = Long.parseLong(endValue);
                if (suffixLength <= 0) throw new UnsatisfiedRangeException();
                long start = Math.max(size - suffixLength, 0);
                return new ByteRange(start, size - 1, true);
            }
            long start = Long.parseLong(startValue);
            if (start < 0 || start >= size) throw new UnsatisfiedRangeException();
            long end = endValue.isEmpty() ? size - 1 : Long.parseLong(endValue);
            if (end < start) throw new UnsatisfiedRangeException();
            return new ByteRange(start, Math.min(end, size - 1), true);
        } catch (NumberFormatException exception) {
            throw new UnsatisfiedRangeException();
        }
    }

    private static void skipFully(InputStream input, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = input.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else if (input.read() == -1) {
                throw new IOException("Media object ended before the requested range");
            } else {
                remaining--;
            }
        }
    }

    private static void copy(InputStream input, java.io.OutputStream output, long count) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long remaining = count;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read == -1) throw new IOException("Media object ended before the requested range");
            output.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private static boolean inlineSafeMimeType(String value, MediaDeliveryPort.Disposition disposition) {
        if (disposition == MediaDeliveryPort.Disposition.ATTACHMENT || value == null) return false;
        MediaType parsed = safeMediaType(value);
        String mimeType = (parsed.getType() + "/" + parsed.getSubtype()).toLowerCase(Locale.ROOT);
        return (mimeType.startsWith("image/") && !"image/svg+xml".equals(mimeType))
                || mimeType.startsWith("video/")
                || mimeType.startsWith("audio/")
                // ASS/SSA subtitles and lyrics are stored as UTF-8 plain text by the upload pipeline.
                || "text/plain".equals(mimeType)
                || "text/vtt".equals(mimeType)
                || "application/x-subrip".equals(mimeType)
                || "application/ttml+xml".equals(mimeType);
    }

    private static MediaType safeMediaType(String value) {
        try {
            return MediaType.parseMediaType(value);
        } catch (IllegalArgumentException exception) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private static URI safeLegacyRemoteUri(String value) {
        try {
            URI uri = URI.create(value);
            if (("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null) return uri;
        } catch (IllegalArgumentException ignored) {
            // 统一转换为 404，既不暴露内部存储信息，也不允许非 HTTP 跳转。
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Legacy media URL is unavailable");
    }

    private static String contentDisposition(String filename, MediaDeliveryPort.Disposition disposition) {
        String safe = filename == null || filename.isBlank() ? "download" : filename;
        return org.springframework.http.ContentDisposition.builder(
                        disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? "attachment" : "inline")
                .filename(safe, java.nio.charset.StandardCharsets.UTF_8)
                .build()
                .toString();
    }

    public record AccessUrlResponse(String url, Instant expiresAt) {
    }

    private record ByteRange(long start, long end, boolean partial) {
        private static ByteRange complete(long size) {
            return new ByteRange(0, size - 1, false);
        }

        private long length() {
            return end - start + 1;
        }
    }

    private static final class UnsatisfiedRangeException extends RuntimeException {
    }
}
