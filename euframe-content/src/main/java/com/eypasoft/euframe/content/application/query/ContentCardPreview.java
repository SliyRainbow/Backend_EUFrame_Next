package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;

/** Shared preview contract for category feeds and search cards. */
final class ContentCardPreview {
    private ContentCardPreview() { }

    static ContentFeedView.PreviewView from(
            ContentFeedReader.PreviewData preview,
            ContentFeedView.CoverView cover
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
            case ContentFeedReader.GameData game -> new ContentFeedView.GamePreview("GAME", text(game.engine()));
        };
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
