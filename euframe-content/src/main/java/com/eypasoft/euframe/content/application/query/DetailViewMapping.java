package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;

import java.net.URI;
import java.util.Map;

/**
 * 详情视图的共用映射：作品当前内容的视图与修订稿的视图都从这里取媒体地址与文本口径，两边不会各写一份。
 */
final class DetailViewMapping {

    private final MediaDeliveryPort mediaDelivery;

    DetailViewMapping(MediaDeliveryPort mediaDelivery) {
        this.mediaDelivery = mediaDelivery;
    }

    ContentArticleDetailView.MediaSourceView media(MediaAsset asset) {
        return new ContentArticleDetailView.MediaSourceView(
                id(asset.id()), mediaDelivery.publicUrl(asset), asset.mimeType(), asset.byteSize(),
                asset.durationMs(), asset.width(), asset.height()
        );
    }

    /** 作品必须有的主媒体（正片、音频、图集图片）：缺失或未就绪说明数据坏了 */
    ContentArticleDetailView.MediaSourceView requiredMedia(long assetId, Map<Long, MediaAsset> assets) {
        MediaAsset asset = assets.get(assetId);
        if (asset == null) throw new IllegalStateException("Required media asset " + assetId + " does not exist");
        if (asset.status() != MediaAssetStatus.READY) {
            throw new IllegalStateException("Required media asset " + assetId + " is not ready");
        }
        return media(asset);
    }

    /** 可有可无的媒体（封面、海报）：缺失或未就绪就不展示 */
    ContentArticleDetailView.MediaSourceView optionalMedia(Long assetId, Map<Long, MediaAsset> assets) {
        MediaAsset asset = readyAsset(assetId, assets);
        return asset == null ? null : media(asset);
    }

    /**
     * 作者与审核员看到的引用（修订稿里的、完整详情里的）：可用就完整给出；已不可用（被隔离、删除、未就绪）只留资产 id——
     * 编辑器要原样回传它，审核台据此提示文件不可用，作品再次写入、修订稿生效时的校验会拦下它。
     */
    ContentArticleDetailView.MediaSourceView referencedMedia(Long assetId, Map<Long, MediaAsset> assets) {
        if (assetId == null) return null;
        MediaAsset asset = readyAsset(assetId, assets);
        return asset == null
                ? new ContentArticleDetailView.MediaSourceView(id(assetId), null, null, 0, null, null, null)
                : media(asset);
    }

    static MediaAsset readyAsset(Long assetId, Map<Long, MediaAsset> assets) {
        if (assetId == null) return null;
        MediaAsset asset = assets.get(assetId);
        return asset == null || asset.status() != MediaAssetStatus.READY ? null : asset;
    }

    static String id(long id) {
        return Long.toString(id);
    }

    /** 修订稿里新加的子项还没有 id */
    static String optionalId(Long id) {
        return id == null ? null : Long.toString(id);
    }

    static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 网盘链接公开展示的只有域名，让读者在登录前就知道是哪家网盘 */
    static String host(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host;
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }
}
