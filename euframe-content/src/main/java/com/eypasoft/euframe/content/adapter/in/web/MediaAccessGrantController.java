package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.security.MediaTicketContext;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.content.application.port.in.AuthorizeMediaAssetUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/** Authorizes one use of a media asset without reading its bytes or exposing storage credentials. */
@RestController
public class MediaAccessGrantController {
    private final AuthorizeMediaAssetUseCase authorization;
    private final MediaDeliveryPort delivery;
    private final DownloadRateGuard downloadLimits;
    private final ClientIpResolver ips;
    private final MediaSessionCookies sessions;
    private final MediaDownloadTickets downloads;
    private final JwtUtil tokens;

    public MediaAccessGrantController(AuthorizeMediaAssetUseCase authorization, MediaDeliveryPort delivery,
                                      DownloadRateGuard downloadLimits, ClientIpResolver ips, MediaSessionCookies sessions,
                                      MediaDownloadTickets downloads, JwtUtil tokens) {
        this.authorization = authorization;
        this.delivery = delivery;
        this.downloadLimits = downloadLimits;
        this.ips = ips;
        this.sessions = sessions;
        this.downloads = downloads;
        this.tokens = tokens;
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
        if (!download && input.articleId() != null) throw new BusinessException(400, "media.invalid_grant", "预览许可不接受下载作品标识");
        if (download) downloadLimits.enforce(viewer == null ? null : viewer.getId(), ips.resolve(request));
        MediaAsset asset = authorization.readable(assetId, download, input.articleId(), viewer);
        if (asset == null) throw new BusinessException(404, "media.asset_not_found", "媒体不存在或不可访问");
        var disposition = download ? MediaDeliveryPort.Disposition.ATTACHMENT : MediaDeliveryPort.Disposition.INLINE;
        if (!download && !MediaAssetContentController.inlineSafeMimeType(asset.mimeType(), disposition)) {
            throw new BusinessException(403, "media.preview_unsupported", "此文件不支持在线预览");
        }
        Grant grant = viewer != null && viewer.isNativeClient()
                ? nativeGrant(asset, disposition, input.articleId(), viewer, request, response)
                : browserGrant(asset, disposition, input.articleId(), request, response);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .varyBy("Cookie", "Authorization").body(new ApiData<>(grant));
    }

    private Grant nativeGrant(MediaAsset asset, MediaDeliveryPort.Disposition disposition, Long articleId,
                              AuthenticatedAccount viewer, HttpServletRequest request, HttpServletResponse response) {
        if (delivery.deliversThroughGateway(asset)) {
            return readGrant(delivery.gatewayLink(asset, disposition, sessions.ensure(request, response), authorization.exposure(asset)), "include");
        }
        var direct = delivery.directRead(asset, disposition);
        if (direct.isPresent()) return readGrant(direct.get(), "omit");
        String usage = disposition == MediaDeliveryPort.Disposition.ATTACHMENT ? "attachment" : "inline";
        String url = "/api/v1/media/" + asset.id() + "/content?disposition=" + usage
                + (articleId == null ? "" : "&articleId=" + articleId);
        String token = tokens.generateMediaTicket(viewer, new MediaTicketContext(asset.id(), usage, articleId));
        return new Grant(url, Instant.now().plusSeconds(JwtUtil.MEDIA_LIFETIME_SECONDS), "GET", Map.of("Authorization", "Bearer " + token), "omit");
    }

    private Grant browserGrant(MediaAsset asset, MediaDeliveryPort.Disposition disposition, Long articleId,
                               HttpServletRequest request, HttpServletResponse response) {
        if (delivery.deliversThroughGateway(asset)) {
            return readGrant(delivery.gatewayLink(asset, disposition, sessions.ensure(request, response), authorization.exposure(asset)), "include");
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
