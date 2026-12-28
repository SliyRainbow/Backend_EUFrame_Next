package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.RevealGameDownloadLinkUseCase;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 游戏网盘链接的发放。公开详情只有链接名称、平台与域名；完整地址与提取码从这里取：
 * 始终要求登录（不随下载策略的登录开关放开——外链是抓取与引流的重灾区），并计入下载限流，每次发放记日志。
 * 限流先于查询：既保护查询不被刷，也不向未登录者泄露链接是否存在。
 */
@RestController
@RequestMapping("/api/v1/content/games/links")
public class GameDownloadLinkController {

    private static final Logger log = LoggerFactory.getLogger(GameDownloadLinkController.class);

    private final RevealGameDownloadLinkUseCase links;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final DownloadRateGuard downloadGuard;
    private final ClientIpResolver clientIpResolver;

    public GameDownloadLinkController(
            RevealGameDownloadLinkUseCase links,
            GetViewerContentRatingUseCase viewerRatings,
            DownloadRateGuard downloadGuard,
            ClientIpResolver clientIpResolver
    ) {
        this.links = links;
        this.viewerRatings = viewerRatings;
        this.downloadGuard = downloadGuard;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping(value = "/{linkId}", produces = "application/json")
    public ResponseEntity<ApiData<RevealedLinkResponse>> reveal(
            @PathVariable long linkId,
            @AuthenticationPrincipal AuthenticatedAccount viewer,
            HttpServletRequest request
    ) {
        AuthenticatedAccount authenticated = AuthenticatedPrincipals.requireAccount(viewer, "请登录后获取下载链接");
        String clientIp = clientIpResolver.resolve(request);
        downloadGuard.enforce(authenticated.getId(), clientIp);

        return links.reveal(linkId, authenticated.getId(), viewerRatings.viewerRating(authenticated))
                .map(link -> {
                    log.info("download link granted linkId={} articleId={} userId={} ip={}",
                            linkId, link.articleId(), authenticated.getId(), clientIp);
                    return ResponseEntity.ok()
                            .cacheControl(CacheControl.noStore())
                            .header("Referrer-Policy", "no-referrer")
                            .body(new ApiData<>(new RevealedLinkResponse(link.url(), link.extractionCode())));
                })
                .orElseThrow(() -> new BusinessException(404, "下载链接不存在或不可访问"));
    }

    public record RevealedLinkResponse(String url, String extractionCode) { }
}
