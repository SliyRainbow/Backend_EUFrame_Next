package com.eypasoft.euframe.content.adapter.out.persistence;

/**
 * 作品资产引用来源，与 {@code content.article_media.source_kind} 约束保持一致。
 */
enum MediaSourceKind {
    /** content.article.cover_asset_id —— 唯一一个来源不是子表行的引用（source_id 恒为 0）。 */
    ARTICLE_COVER,
    /** content.article_asset.asset_id —— 附加文件（ATTACHMENT / SOURCE / DOWNLOAD / PROMOTION）。 */
    ARTICLE_ASSET,
    ARTICLE_DOWNLOAD,
    /** content.video_episode 的 video_asset_id（role=VIDEO）或 poster_asset_id（role=POSTER）。 */
    VIDEO_EPISODE,
    /** content.video_subtitle.asset_id。 */
    VIDEO_SUBTITLE,
    /** content.music_track 的 audio_asset_id（role=AUDIO）或 cover_asset_id（role=TRACK_COVER）。 */
    MUSIC_TRACK,
    /** content.music_lyrics.source_asset_id。 */
    MUSIC_LYRICS,
    /** content.gallery_image 的 image_asset_id（role=GALLERY_IMAGE）或 thumbnail_asset_id（role=GALLERY_THUMBNAIL）。 */
    GALLERY_IMAGE,
    /** content.game_package.asset_id。 */
    GAME_PACKAGE,
    /** content.literature_chapter_image.asset_id —— 已发布章节正文里的本站插图（role 恒为 BODY_IMAGE）。 */
    LITERATURE_CHAPTER_IMAGE
}
