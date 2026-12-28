package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.common.security.MediaTicketContext;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.content.application.port.in.AuthorizeMediaAssetUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 媒体资产访问许可签发控制器（控制面鉴权与限流，数据面直连交付）。
 *
 * <p>在不读取底层对象字节流、不暴露长期存储密钥的前提下，统一执行通行证分级校验及后台可配的预览/下载双维度限流：
 * 第一方同域网页签发绑定 {@code euframe_media} 会话 Cookie 的网关链接；已认证开放 API 客户端（{@code Bearer}）与
 * 受控跨源联调前端签发短效免 Cookie 的 {@code OPEN} 绑定域网关链接，确保跨端直连兼容且零应用服务器带宽消耗。</p>
 */
@RestController
public class MediaAccessGrantController {
    private final AuthorizeMediaAssetUseCase authorization;
    private final MediaDeliveryPort delivery;
    private final DownloadRateGuard downloadLimits;
    private final ClientIpResolver ips;
    private final MediaSessionCookies sessions;
    private final MediaDownloadTickets downloads;
    private final JwtUtil tokens;
    private final MediaRequestPolicy requestPolicy;

    public MediaAccessGrantController(AuthorizeMediaAssetUseCase authorization, MediaDeliveryPort delivery,
                                      DownloadRateGuard downloadLimits, ClientIpResolver ips, MediaSessionCookies sessions,
                                      MediaDownloadTickets downloads, JwtUtil tokens) {
        this(authorization, delivery, downloadLimits, ips, sessions, downloads, tokens, new MediaRequestPolicy(List.of()));
    }

    @Autowired
    public MediaAccessGrantController(AuthorizeMediaAssetUseCase authorization, MediaDeliveryPort delivery,
                                      DownloadRateGuard downloadLimits, ClientIpResolver ips, MediaSessionCookies sessions,
                                      MediaDownloadTickets downloads, JwtUtil tokens, MediaRequestPolicy requestPolicy) {
        this.authorization = authorization;
        this.delivery = delivery;
        this.downloadLimits = downloadLimits;
        this.ips = ips;
        this.sessions = sessions;
        this.downloads = downloads;
        this.tokens = tokens;
        this.requestPolicy = requestPolicy;
    }

    public enum Purpose { PREVIEW, DOWNLOAD }
    public record Request(@NotNull Purpose purpose, @Positive Long articleId) { }
    public record Grant(String url, Instant expiresAt, String method, Map<String, String> headers, String credentials) {
        @Override public String toString() { return "MediaAccessGrant[expiresAt=" + expiresAt + "]"; }
    }

    @PostMapping(value = "/api/v1/media/{assetId}/grants", produces = "application/json")
    public ResponseEntity<ApiData<Grant>> issue(@PathVariable @Positive long assetId, @Valid @RequestBody Request input,
                                                @AuthenticationPrincipal AuthenticatedAccount viewer,
                                                HttpServletRequest request, HttpServletResponse response) {
        boolean download = input.purpose() == Purpose.DOWNLOAD;
        if (!download && input.articleId() != null) {
            throw new BusinessException(400, "media.invalid_grant", "预览许可不接受下载作品标识");
        }
        boolean nativeClient = viewer != null && viewer.isNativeClient();
        String origin = request.getHeader("Origin");
        if (!nativeClient && origin != null && !requestPolicy.isAllowedSiteOrigin(origin)) {
            throw new BusinessException(401, "media.auth_required", "跨域获取媒体访问许可请先携带开放接口访问令牌");
        }
        Long viewerId = viewer == null ? null : viewer.getId();
        String clientIp = ips.resolve(request);
        if (download) {
            downloadLimits.enforce(viewerId, clientIp);
        } else {
            downloadLimits.enforcePreview(viewerId, clientIp);
        }
        var disposition = download ? MediaDeliveryPort.Disposition.ATTACHMENT : MediaDeliveryPort.Disposition.INLINE;
        AuthorizeMediaAssetUseCase.AuthorizedAsset authorized = authorization.authorize(
                assetId,
                download,
                input.articleId(),
                viewer,
                candidate -> !nativeClient
                        && (download || MediaAssetContentController.inlineSafeMimeType(candidate.mimeType(), disposition))
                        && delivery.deliversThroughGateway(candidate)
                        && !requestPolicy.requiresCookielessSiteGrant(request, delivery.sessionCookieDomain())
        );
        if (authorized == null) throw new BusinessException(404, "media.asset_not_found", "媒体不存在或不可访问");
        MediaAsset asset = authorized.asset();
        if (!download && !MediaAssetContentController.inlineSafeMimeType(asset.mimeType(), disposition)) {
            throw new BusinessException(403, "media.preview_unsupported", "此文件不支持在线预览");
        }
        Grant grant = nativeClient
                ? nativeGrant(asset, disposition, input.articleId(), viewer)
                : browserGrant(asset, authorized.exposure(), disposition, input.articleId(), request, response);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .varyBy("Cookie", "Authorization", "Origin").body(new ApiData<>(grant));
    }

    private Grant nativeGrant(MediaAsset asset, MediaDeliveryPort.Disposition disposition, Long articleId,
                              AuthenticatedAccount viewer) {
        if (delivery.deliversThroughGateway(asset)) {
            return readGrant(delivery.openGatewayLink(asset, disposition), "omit");
        }
        var direct = delivery.directRead(asset, disposition);
        if (direct.isPresent()) return readGrant(direct.get(), "omit");
        String usage = disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? "attachment" : "inline";
        String url = "/api/v1/media/" + asset.id() + "/content?disposition=" + usage
                + (articleId == null ? "" : "&articleId=" + articleId);
        String token = tokens.generateMediaTicket(viewer, new MediaTicketContext(asset.id(), usage, articleId));
        return new Grant(url, Instant.now().plusSeconds(JwtUtil.MEDIA_LIFETIME_SECONDS), "GET", Map.of("Authorization", "Bearer " + token), "omit");
    }

    private Grant browserGrant(MediaAsset asset, MediaDeliveryPort.Exposure exposure,
                               MediaDeliveryPort.Disposition disposition, Long articleId,
                               HttpServletRequest request, HttpServletResponse response) {
        if (delivery.deliversThroughGateway(asset)) {
            if (requestPolicy.requiresCookielessSiteGrant(request, delivery.sessionCookieDomain())) {
                return readGrant(delivery.openGatewayLink(asset, disposition), "omit");
            }
            MediaDeliveryPort.Exposure resolvedExposure = exposure != null ? exposure : authorization.exposure(asset);
            return readGrant(delivery.gatewayLink(asset, disposition, sessions.ensure(request, response), resolvedExposure), "include");
        }
        var direct = delivery.directRead(asset, disposition);
        if (direct.isPresent()) return readGrant(direct.get(), "omit");
        String url = "/api/v1/media/" + asset.id() + "/content";
        Instant expires = Instant.now().plusSeconds(JwtUtil.MEDIA_LIFETIME_SECONDS);
        if (disposition == MediaDeliveryPort.Disposition.ATTACHMENT) {
            var ticket = downloads.issue(asset.id(), sessions.ensure(request, response));
            url += "?disposition=attachment&ticket=" + ticket.ticket() + (articleId == null ? "" : "&articleId=" + articleId);
            expires = ticket.expiresAt();
        }
        return new Grant(url, expires, "GET", Map.of(), "include");
    }

    private static Grant readGrant(MediaDeliveryPort.AccessGrant grant, String credentials) {
        return new Grant(grant.url(), grant.expiresAt(), "GET", Map.of(), credentials);
    }
}
