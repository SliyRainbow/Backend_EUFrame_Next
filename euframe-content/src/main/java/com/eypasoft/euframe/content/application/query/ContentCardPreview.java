package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentFeedView;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 内容卡片预览投影装配器，供频道信息流与搜索结果列表共用。 */
final class ContentCardPreview {
    private ContentCardPreview() { }

    static void collectAssetIds(ContentFeedReader.PreviewData preview, Collection<Long> assetIds) {
        if (preview instanceof ContentFeedReader.GameData game && !game.screenshotAssetIds().isEmpty()) {
            assetIds.addAll(game.screenshotAssetIds());
        }
    }

    static ContentFeedView.PreviewView from(
            ContentFeedReader.PreviewData preview,
            ContentFeedView.CoverView cover,
            Map<Long, MediaAsset> mediaAssets,
            MediaDeliveryPort delivery
    ) {
        return switch (preview) {
            case null -> null;
            case ContentFeedReader.VideoData video -> new ContentFeedView.VideoPreview("VIDEO", video.durationMs());
            case ContentFeedReader.MusicData music -> new ContentFeedView.MusicPreview(
                    "MUSIC", text(music.artist()), text(music.album()), music.durationMs()
            );
            case ContentFeedReader.LiteratureData literature -> new ContentFeedView.LiteraturePreview(
                    "LITERATURE", literature.wordCount(), literature.readingMinutes()
            );
            case ContentFeedReader.GalleryData gallery -> new ContentFeedView.GalleryPreview(
                    "GALLERY", text(gallery.layoutStyle()), aspectRatio(cover)
            );
            case ContentFeedReader.GameData game -> new ContentFeedView.GamePreview(
                    "GAME", text(game.engine()), game.platforms(), resolveScreenshots(game, mediaAssets, delivery)
            );
        };
    }

    private static List<String> resolveScreenshots(
            ContentFeedReader.GameData game,
            Map<Long, MediaAsset> mediaAssets,
            MediaDeliveryPort delivery
    ) {
        if (game.screenshotAssetIds().isEmpty() || mediaAssets.isEmpty() || delivery == null) return List.of();
        List<String> urls = new ArrayList<>(game.screenshotAssetIds().size());
        for (Long assetId : game.screenshotAssetIds()) {
            MediaAsset asset = mediaAssets.get(assetId);
            if (asset != null && asset.status() == MediaAssetStatus.READY && asset.kind() == MediaKind.IMAGE) {
                String url = delivery.publicUrl(asset);
                if (url != null && !url.isBlank()) urls.add(url);
            }
        }
        return List.copyOf(urls);
    }

    private static String aspectRatio(ContentFeedView.CoverView cover) {
        if (cover == null || cover.width() == null || cover.height() == null) return "16:9";
        double ratio = cover.width() / (double) cover.height();
        if (ratio < 1.05d) return "1:1";
        if (ratio < 1.45d) return "4:5";
        return "16:9";
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }
}
