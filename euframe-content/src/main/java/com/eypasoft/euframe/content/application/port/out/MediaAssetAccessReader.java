package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.model.ContentRating;

public interface MediaAssetAccessReader {

    /**
     * 不靠所有权也能读的资产：公开素材（头像、横幅、论坛与商城图片），或挂在「已发布、公开可读、
     * 且分级不超过查看者上限」的文章下。这是媒体字节的鉴权判定——分级必须在这里一并判掉，
     * 否则封面/正片字节可以绕过前台列表过滤被直连拉取。
     */
    boolean isReadableAt(long assetId, ContentRating viewerRating);

    default boolean isReadableBy(long assetId, ContentRating viewerRating, Long viewerId) {
        return isReadableAt(assetId, viewerRating);
    }

    default boolean isDownloadableBy(long assetId, ContentRating viewerRating, Long viewerId) {
        return isReadableBy(assetId, viewerRating, viewerId);
    }

    default boolean isDownloadableBy(long assetId, ContentRating viewerRating, Long viewerId, Long articleId) {
        return isDownloadableBy(assetId, viewerRating, viewerId);
    }

    /** Single-pass inline read decision carrying both viewer readability and guest (public) exposure. */
    default AccessDecision evaluateReadAccess(long assetId, ContentRating viewerRating, Long viewerId,
                                              ContentRating guestRating) {
        boolean readable = isReadableBy(assetId, viewerRating, viewerId);
        if (!readable) return new AccessDecision(false, false);
        boolean publiclyReadable = (viewerId == null && viewerRating == guestRating)
                || isReadableAt(assetId, guestRating);
        return new AccessDecision(true, publiclyReadable);
    }

    record AccessDecision(boolean readable, boolean publiclyReadable) { }
}
