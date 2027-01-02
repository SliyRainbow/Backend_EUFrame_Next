package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.MediaTicketContext;
import com.eypasoft.euframe.content.application.port.in.AuthorizeMediaAssetUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
public class MediaAssetContentController {

    private static final Pattern SINGLE_RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");
    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    /**
     * 媒体响应的私有缓存策略。
     *
     * <p>浏览器复用缓存前必须重新验证，共享缓存不得保存媒体字节。ETag 包含内容身份与下载方式，
     * 内容未变化时可节省传输；返回 304 前仍须校验资产的当前访问权限。</p>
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

    private final AuthorizeMediaAssetUseCase authorization;
    private final ObjectStorageProviderRegistry storageProviders;
    private final MediaDeliveryPort delivery;
    private final MediaSessionCookies sessions;
    private final MediaRequestPolicy requestPolicy;
    private final MediaDownloadTickets downloadTickets;

    public MediaAssetContentController(
            AuthorizeMediaAssetUseCase authorization,
            ObjectStorageProviderRegistry storageProviders,
            MediaDeliveryPort delivery,
            MediaSessionCookies sessions,
            MediaRequestPolicy requestPolicy,
            MediaDownloadTickets downloadTickets
    ) {
        this.authorization = authorization;
        this.storageProviders = storageProviders;
        this.delivery = delivery;
        this.sessions = sessions;
        this.requestPolicy = requestPolicy;
        this.downloadTickets = downloadTickets;
    }

    /**
     * 持久媒体地址。浏览器请求检查 Fetch Metadata，原生请求检查限定用途的媒体票据，
     * 随后执行当前对象权限校验。远端资产通过限时地址直接交付，仅本地存储由应用返回字节。
     */
    @GetMapping("/api/v1/media/{assetId}/content")
    public ResponseEntity<StreamingResponseBody> content(
            @PathVariable long assetId,
            @RequestParam(defaultValue = "inline") String disposition,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            HttpServletRequest request,
            HttpServletResponse servletResponse
    ) {
        MediaDeliveryPort.Disposition requestedDisposition = parseDisposition(disposition);
        boolean nativeTicket = request.getAttribute(MediaTicketContext.REQUEST_ATTRIBUTE) instanceof MediaTicketContext;
        AuthenticatedAccount account = currentAccount();
        if (!nativeTicket && account != null && account.isNativeClient()) {
            throw new BusinessException(403, "media.grant_required", "请使用媒体访问许可读取文件");
        }
        if (!nativeTicket && !requestPolicy.allows(request, requestedDisposition)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        boolean download = requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT;
        AtomicReference<Boolean> gatewayDelivery = new AtomicReference<>();
        AtomicReference<Optional<String>> cookieDomain = new AtomicReference<>();
        AuthorizeMediaAssetUseCase.AuthorizedAsset authorizedAsset = authorization.authorize(
                assetId,
                download,
                download ? downloadArticleId(request) : null,
                account,
                candidate -> !nativeTicket
                        && !download
                        && inlineSafeMimeType(candidate.mimeType(), requestedDisposition)
                        && deliversThroughGateway(candidate, gatewayDelivery)
                        && !requestPolicy.requiresCookielessSiteGrant(request, sessionCookieDomain(cookieDomain))
        );
        if (authorizedAsset == null) return ResponseEntity.notFound().build();
        MediaAsset asset = authorizedAsset.asset();

        if (requestedDisposition == MediaDeliveryPort.Disposition.INLINE
                && !inlineSafeMimeType(asset.mimeType(), requestedDisposition)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }

        ObjectStorageProvider resolvedProvider = null;
        if (nativeTicket) {
            if (asset.isExternalLink()) {
                throw new BusinessException(409, "media.grant_refresh_required", "媒体位置已变化，请重新取得访问许可");
            }
            resolvedProvider = storageProviders.require(asset.storageLocationCode());
            if (!resolvedProvider.describe().supports(StorageCapability.LOCAL_BYTES)) {
                throw new BusinessException(409, "media.grant_refresh_required", "媒体位置已变化，请重新取得访问许可");
            }
        }
        if (deliversThroughGateway(asset, gatewayDelivery)) {
            // Attachment delivery requires an access grant with the download policy and rate limit applied.
            if (requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
            }
            if (requestPolicy.requiresCookielessSiteGrant(request, sessionCookieDomain(cookieDomain))) {
                MediaDeliveryPort.AccessGrant openLink = delivery.openGatewayLink(asset, MediaDeliveryPort.Disposition.INLINE);
                return ResponseEntity.<StreamingResponseBody>status(HttpStatus.TEMPORARY_REDIRECT)
                        .location(URI.create(openLink.url()))
                        .cacheControl(CacheControl.noStore())
                        .build();
            }
            // A browser without a session gets one here. Its first page can ask for many files at once, each
            // starting a session of its own, and only the cookie it keeps last matches: such a redirect is not cached.
            Optional<MediaDeliveryPort.BrowserSession> existing = sessions.read(request);
            existing.ifPresent(session -> sessions.shareWithGateway(session, servletResponse));
            MediaDeliveryPort.Exposure exposure = authorizedAsset.exposure() != null
                    ? authorizedAsset.exposure() : authorization.exposure(asset);
            MediaDeliveryPort.AccessGrant link = delivery.gatewayLink(asset, MediaDeliveryPort.Disposition.INLINE,
                    existing.orElseGet(() -> sessions.issue(servletResponse)), exposure);
            CacheControl redirectCache = existing.isEmpty() ? CacheControl.noStore()
                    : exposure == MediaDeliveryPort.Exposure.PUBLIC ? PUBLIC_REDIRECT_CACHE : RESTRICTED_REDIRECT_CACHE;
            return ResponseEntity.<StreamingResponseBody>status(HttpStatus.TEMPORARY_REDIRECT)
                    .location(URI.create(link.url()))
                    .cacheControl(redirectCache)
                    .build();
        }

        if (!nativeTicket) {
            var direct = delivery.directRead(asset, requestedDisposition);
            if (direct.isPresent()) {
                if (requestedDisposition == MediaDeliveryPort.Disposition.ATTACHMENT) {
                    throw new BusinessException(403, "media.download_grant_required", "请先申请下载许可");
                }
                return ResponseEntity.<StreamingResponseBody>status(HttpStatus.TEMPORARY_REDIRECT)
                        .location(validatedRedirectUri(direct.get().url())).cacheControl(CacheControl.noStore()).build();
            }
        }

        boolean head = "HEAD".equals(request.getMethod());
        if (nativeTicket || requestedDisposition != MediaDeliveryPort.Disposition.ATTACHMENT) {
            return localContent(asset, requestedDisposition, rangeHeader, ifNoneMatch, head, resolvedProvider);
        }

        var session = sessions.read(request);
        String ticket = request.getParameter("ticket");
        if (session.isEmpty() || !MediaDownloadTickets.wellFormed(ticket)) return downloadForbidden();
        var result = localContent(asset, requestedDisposition, rangeHeader, ifNoneMatch, head, resolvedProvider);
        boolean authorized = result.hasBody()
                ? downloadTickets.consume(asset.id(), session.get(), ticket)
                : downloadTickets.matches(asset.id(), session.get(), ticket);
        return authorized ? result : downloadForbidden();
    }

    private boolean deliversThroughGateway(MediaAsset asset, AtomicReference<Boolean> cached) {
        Boolean known = cached.get();
        if (known != null) return known;
        boolean result = delivery.deliversThroughGateway(asset);
        cached.set(result);
        return result;
    }

    private Optional<String> sessionCookieDomain(AtomicReference<Optional<String>> cached) {
        Optional<String> known = cached.get();
        if (known != null) return known;
        Optional<String> result = delivery.sessionCookieDomain();
        cached.set(result);
        return result;
    }

    private static ResponseEntity<StreamingResponseBody> downloadForbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
    }

    /** 先确定状态和响应头，仅实际传输时才打开本地文件。 */
    private ResponseEntity<StreamingResponseBody> localContent(MediaAsset asset, MediaDeliveryPort.Disposition requestedDisposition,
                                                               String rangeHeader, String ifNoneMatch, boolean head,
                                                               ObjectStorageProvider resolvedProvider) {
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

        ObjectStorageProvider provider = resolvedProvider != null
                ? resolvedProvider : storageProviders.require(asset.storageLocationCode());
        if (!provider.describe().supports(StorageCapability.LOCAL_BYTES)) {
            throw new BusinessException(503, "storage.direct_delivery_required", "存储位置未提供直接读取能力");
        }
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
        if (head) return response.build();
        StreamingResponseBody body = output -> {
            boolean nativeRange = range.partial() && provider.describe().supports(StorageCapability.RANGE_READ);
            try (InputStream input = nativeRange
                    ? provider.openObjectRange(object, new ObjectReadRange(range.start(), range.length(), stat.get()))
                    : provider.openObjectForInspection(object)) {
                if (!nativeRange) skipFully(input, range.start());
                copy(input, output, range.length());
            }
        };
        return response.body(body);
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
     * 生成包含内容身份和下载方式的强 ETag。
     *
     * <p>使用实际 SHA-256；摘要为 {@link #PLACEHOLDER_SHA256} 时使用资产标识及更新时间。
     * 两类来源使用不同前缀，并纳入 disposition，避免复用其他下载方式的响应表示。</p>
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

    static boolean inlineSafeMimeType(String value, MediaDeliveryPort.Disposition disposition) {
        if (disposition == MediaDeliveryPort.Disposition.ATTACHMENT || value == null) return false;
        MediaType parsed = safeMediaType(value);
        String mimeType = (parsed.getType() + "/" + parsed.getSubtype()).toLowerCase(Locale.ROOT);
        return (mimeType.startsWith("image/") && !"image/svg+xml".equals(mimeType))
                || mimeType.startsWith("video/")
                || mimeType.startsWith("audio/")
                // ASS/SSA subtitles and lyrics are stored as UTF-8 plain text by the upload pipeline.
                || "text/plain".equals(mimeType)
                || "text/x-ssa".equals(mimeType)
                || "text/vtt".equals(mimeType)
                || "application/x-subrip".equals(mimeType);
    }

    private static MediaType safeMediaType(String value) {
        try {
            return MediaType.parseMediaType(value);
        } catch (IllegalArgumentException exception) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private static URI validatedRedirectUri(String value) {
        try {
            URI uri = URI.create(value);
            if (("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null) return uri;
        } catch (IllegalArgumentException ignored) {
            // 统一转换为 404，既不暴露内部存储信息，也不允许非 HTTP 跳转。
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Media URL is unavailable");
    }

    private static String contentDisposition(String filename, MediaDeliveryPort.Disposition disposition) {
        String safe = filename == null || filename.isBlank() ? "download" : filename;
        return org.springframework.http.ContentDisposition.builder(
                        disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? "attachment" : "inline")
                .filename(safe, java.nio.charset.StandardCharsets.UTF_8)
                .build()
                .toString();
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
