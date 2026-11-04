package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Optional;

/**
 * 向登录读者发放游戏网盘链接的完整地址与提取码。
 *
 * <p>登录要求与下载限流在 web 入口统一执行（与签发下载 URL 同一套 {@code DownloadRateGuard}），
 * 这里只按作品可见性与分级判定这条链接能不能给。</p>
 */
public interface RevealGameDownloadLinkUseCase {

    Optional<RevealedLink> reveal(long linkId, long viewerId, ContentRating viewerRating);

    record RevealedLink(long articleId, String url, String extractionCode) { }
}
