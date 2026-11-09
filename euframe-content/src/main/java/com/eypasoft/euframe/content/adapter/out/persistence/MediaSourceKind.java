package com.eypasoft.euframe.content.adapter.out.persistence;

/**
 * {@code content.article_media.source_kind} 的取值：一条资产引用物理上存在哪张表。
 *
 * <p>存在的意义是让「替换某个资产」能定向更新那一行。此前 {@code replaceReviewAsset}
 * 对 10 张表各发一条盲目 UPDATE（哪怕是一篇文学作品也照跑 10 条），
 * 而且加内容类型时要记得往那串 UPDATE 里补一条——漏了不会报错，只会静默替换不全。</p>
 *
 * <p>现在改成：先从注册表查出这个资产在这篇文章里的**实际**引用，再按 {@code source_kind}
 * 定向更新。配合 {@link #updateStatement} 里**不带 default 分支**的 switch，
 * 新增枚举值会直接编译失败，而不是运行期静默漏改。</p>
 *
 * <p>枚举值必须与 V34 的 {@code ck_article_media_source_kind} 约束保持一致。</p>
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
    LITERATURE_CHAPTER_IMAGE;

    static MediaSourceKind parse(String value) {
        return valueOf(value.trim());
    }

    /**
     * 定向替换该引用的 UPDATE 语句。
     *
     * <p>命名参数：{@code :newAssetId}、{@code :oldAssetId}、{@code :sourceId}、{@code :articleId}。
     * 语句一律带 {@code AND <列> = :oldAssetId} 作为乐观校验——注册表理论上不会过期
     * （触发器同事务维护），但真要过期了我们宁可少改一行，也不要改错一行。</p>
     *
     * <p>同一张表的多个列靠 {@code role} 区分：一个分集同时有视频和封面，
     * 它们是注册表里的两行、两个角色，替换时各自只动自己那一列。</p>
     *
     * @param role {@code content.article_media.role}
     * @throws IllegalStateException 该来源不认识这个角色（意味着注册表数据与代码不一致）
     */
    String updateStatement(String role) {
        return switch (this) {
            case ARTICLE_COVER -> """
                    UPDATE content.article SET cover_asset_id = :newAssetId
                    WHERE id = :articleId AND cover_asset_id = :oldAssetId
                    """;
            case ARTICLE_DOWNLOAD -> """
                    UPDATE content.article_download SET asset_id = :newAssetId
                    WHERE id = :sourceId AND article_id = :articleId AND asset_id = :oldAssetId
                    """;
            case ARTICLE_ASSET -> """
                    UPDATE content.article_asset SET asset_id = :newAssetId
                    WHERE id = :sourceId AND asset_id = :oldAssetId
                    """;
            case VIDEO_EPISODE -> switch (role) {
                case "VIDEO" -> """
                        UPDATE content.video_episode SET video_asset_id = :newAssetId
                        WHERE id = :sourceId AND video_asset_id = :oldAssetId
                        """;
                case "POSTER" -> """
                        UPDATE content.video_episode SET poster_asset_id = :newAssetId
                        WHERE id = :sourceId AND poster_asset_id = :oldAssetId
                        """;
                default -> throw unsupported(role);
            };
            case VIDEO_SUBTITLE -> """
                    UPDATE content.video_subtitle SET asset_id = :newAssetId
                    WHERE id = :sourceId AND asset_id = :oldAssetId
                    """;
            case MUSIC_TRACK -> switch (role) {
                case "AUDIO" -> """
                        UPDATE content.music_track SET audio_asset_id = :newAssetId
                        WHERE id = :sourceId AND audio_asset_id = :oldAssetId
                        """;
                case "TRACK_COVER" -> """
                        UPDATE content.music_track SET cover_asset_id = :newAssetId
                        WHERE id = :sourceId AND cover_asset_id = :oldAssetId
                        """;
                default -> throw unsupported(role);
            };
            case MUSIC_LYRICS -> """
                    UPDATE content.music_lyrics SET source_asset_id = :newAssetId
                    WHERE id = :sourceId AND source_asset_id = :oldAssetId
                    """;
            case GALLERY_IMAGE -> switch (role) {
                case "GALLERY_IMAGE" -> """
                        UPDATE content.gallery_image SET image_asset_id = :newAssetId
                        WHERE id = :sourceId AND image_asset_id = :oldAssetId
                        """;
                case "GALLERY_THUMBNAIL" -> """
                        UPDATE content.gallery_image SET thumbnail_asset_id = :newAssetId
                        WHERE id = :sourceId AND thumbnail_asset_id = :oldAssetId
                        """;
                default -> throw unsupported(role);
            };
            case GAME_PACKAGE -> """
                    UPDATE content.game_package SET asset_id = :newAssetId
                    WHERE id = :sourceId AND asset_id = :oldAssetId
                    """;
            // 插图来自正文里的地址，只换登记会让正文仍指向旧图；审核替换本就排除了 BODY_IMAGE
            case LITERATURE_CHAPTER_IMAGE -> throw new IllegalStateException("章节正文插图不经媒体替换，要换请改正文");
        };
    }

    private IllegalStateException unsupported(String role) {
        return new IllegalStateException(
                "content.article_media 出现了 " + name() + " 不认识的角色：" + role
                        + "（注册表数据与 MediaSourceKind 不一致）");
    }
}
