package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.eypasoft.euframe.content.application.query.DetailViewMapping.host;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.id;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.nullToEmpty;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.readyAsset;
import com.eypasoft.euframe.content.domain.model.ArticleContent;
import com.eypasoft.euframe.content.domain.model.ArticleStatistics;
import com.eypasoft.euframe.content.domain.model.ContentArticle;
import com.eypasoft.euframe.content.domain.model.GalleryContent;
import com.eypasoft.euframe.content.domain.model.GameContent;
import com.eypasoft.euframe.content.domain.model.LiteratureContent;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MusicContent;
import com.eypasoft.euframe.content.domain.model.VideoContent;

/**
 * 把作品当前的内容组装成详情视图：读者的作品详情、作者的编辑器、审核台看到的都是这一个结构。
 */
@Component
public class ArticleDetailViewAssembler {

    private final MediaAssetReader assetReader;
    private final ArticleTaxonomyReader taxonomyReader;
    private final Optional<ArticleAuthorPort> authorPort;
    private final DetailViewMapping mapping;

    public ArticleDetailViewAssembler(
            MediaAssetReader assetReader,
            MediaDeliveryPort mediaDelivery,
            ArticleTaxonomyReader taxonomyReader,
            Optional<ArticleAuthorPort> authorPort
    ) {
        this.assetReader = assetReader;
        this.taxonomyReader = taxonomyReader;
        this.authorPort = authorPort;
        this.mapping = new DetailViewMapping(mediaDelivery);
    }

    /** 线上作品的作者视图；修订稿的视图沿用同一份 */
    public ContentArticleDetailView.AuthorView author(ContentArticle article) {
        return authorPort
                .flatMap(port -> port.findById(article.authorId()))
                .map(value -> new ContentArticleDetailView.AuthorView(
                        id(value.id()), value.displayName(), value.avatarUrl() == null ? "" : value.avatarUrl()
                ))
                .orElse(null);
    }

    /** 读者看的公开详情：会进缓存，网盘只给域名；主媒体取不到说明数据坏了 */
    public ContentArticleDetailView assemblePublic(ContentArticle article) {
        return assemble(article, false);
    }

    /**
     * 作者编辑、审核员审稿看的完整详情：带网盘地址与提取码。引用的文件取不到（被隔离、删除、未就绪）时只留资产 id，
     * 而不是让整页打不开——编辑器原样回传它、审核台据此提示，作品再次写入时的校验会拦下它。
     */
    public ContentArticleDetailView assembleComplete(ContentArticle article) {
        return assemble(article, true);
    }

    private ContentArticleDetailView assemble(ContentArticle article, boolean complete) {
        Map<Long, MediaAsset> assets = assetReader.findAllById(DownloadViewMapping.includeAssets(collectAssetIds(article), article.downloads()));
        ArticleStatistics statistics = article.statistics();
        List<ContentArticleDetailView.TaxonomyView> taxonomy = taxonomyReader.assignmentsOf(article.id()).stream()
                .map(assignment -> new ContentArticleDetailView.TaxonomyView(
                        assignment.dimensionKey(), assignment.dimensionNameZh(), assignment.dimensionNameEn(),
                        id(assignment.termId()), assignment.termKey(), assignment.termNameZh(), assignment.termNameEn()
                ))
                .toList();

        return new ContentArticleDetailView(
                id(article.id()), id(article.authorId()), article.type(), article.status(), article.visibility(),
                article.slug(), article.title(), article.summary() == null ? "" : article.summary(), article.bodyHtml(),
                article.rating(), article.publishedAt(), article.updatedAt(), article.version(), article.tags(),
                taxonomy, optional(article.coverAssetId(), assets, complete), author(article),
                new ContentArticleDetailView.StatisticsView(
                        statistics.views(), statistics.likes(), statistics.comments(), statistics.favorites()
                ),
                typedContent(article.content(), assets, complete), DownloadViewMapping.assemble(article.downloads(), assets)
        );
    }

    /** 主媒体（正片、音频、字幕、图集图片）：公开详情取不到就是数据坏了，完整详情只留 id */
    private ContentArticleDetailView.MediaSourceView required(long assetId, Map<Long, MediaAsset> assets, boolean complete) {
        return complete ? mapping.referencedMedia(assetId, assets) : mapping.requiredMedia(assetId, assets);
    }

    /** 可有可无的媒体（封面、海报、歌词文件）：公开详情取不到就不展示，完整详情只留 id */
    private ContentArticleDetailView.MediaSourceView optional(Long assetId, Map<Long, MediaAsset> assets, boolean complete) {
        return complete ? mapping.referencedMedia(assetId, assets) : mapping.optionalMedia(assetId, assets);
    }

    private ContentArticleDetailView.TypedContentView typedContent(
            ArticleContent content, Map<Long, MediaAsset> assets, boolean complete
    ) {
        return switch (content) {
            case VideoContent video -> new ContentArticleDetailView.VideoContentView(
                    "VIDEO",
                    video.episodes().stream().map(episode -> new ContentArticleDetailView.VideoEpisodeView(
                            id(episode.id()), episode.title(), episode.position(),
                            required(episode.videoAssetId(), assets, complete),
                            optional(episode.posterAssetId(), assets, complete),
                            episode.subtitles().stream().map(subtitle -> new ContentArticleDetailView.VideoSubtitleView(
                                    id(subtitle.id()), subtitle.languageTag(),
                                    subtitle.label() == null ? subtitle.languageTag() : subtitle.label(), subtitle.format(),
                                    subtitle.defaultSubtitle(), subtitle.position(),
                                    required(subtitle.assetId(), assets, complete)
                            )).toList()
                    )).toList()
            );
            case MusicContent music -> new ContentArticleDetailView.MusicContentView(
                    "MUSIC", nullToEmpty(music.albumTitle()), nullToEmpty(music.albumArtist()), music.releaseDate(),
                    music.tracks().stream().map(track -> new ContentArticleDetailView.MusicTrackView(
                            id(track.id()), track.title(), nullToEmpty(track.artist()), track.discNumber(),
                            track.trackNumber(), track.position(), required(track.audioAssetId(), assets, complete),
                            optional(track.coverAssetId(), assets, complete),
                            track.lyrics().stream().map(lyrics -> new ContentArticleDetailView.MusicLyricsView(
                                    id(lyrics.id()), lyrics.languageTag(), lyrics.format(), lyrics.contentText(),
                                    optional(lyrics.sourceAssetId(), assets, complete), lyrics.offsetMs(),
                                    lyrics.defaultLyrics()
                            )).toList()
                    )).toList()
            );
            case LiteratureContent literature -> new ContentArticleDetailView.LiteratureContentView(
                    "LITERATURE", literature.wordCount(), literature.readingMinutes(),
                    literature.chapters().stream().map(chapter -> new ContentArticleDetailView.LiteratureChapterView(
                            id(chapter.id()), chapter.title(), chapter.position(), chapter.wordCount(), chapter.publishedAt()
                    )).toList()
            );
            case GalleryContent gallery -> new ContentArticleDetailView.GalleryContentView(
                    "GALLERY", gallery.layoutStyle(), gallery.images().stream().map(image -> new ContentArticleDetailView.GalleryImageView(
                            id(image.id()), image.position(), nullToEmpty(image.title()), nullToEmpty(image.caption()),
                            nullToEmpty(image.altText()), required(image.imageAssetId(), assets, complete),
                            mapping.optionalMedia(image.thumbnailAssetId(), assets)
                    )).toList()
            );
            case GameContent game -> new ContentArticleDetailView.GameContentView(
                    "GAME", nullToEmpty(game.developer()), nullToEmpty(game.engine()), game.releaseDate(),
                    game.releases().stream().map(release -> gameRelease(release, assets, complete)).toList(),
                    game.media().stream().map(item -> gameMedia(item, assets, complete))
                            .filter(Objects::nonNull).toList()
            );
        };
    }

    private ContentArticleDetailView.GameMediaView gameMedia(
            GameContent.GameMedia item, Map<Long, MediaAsset> assets, boolean complete) {
        MediaAsset asset = readyAsset(item.assetId(), assets);
        if (asset == null) return complete
                ? new ContentArticleDetailView.GameMediaView(item.position(), item.label(), mapping.referencedMedia(item.assetId(), assets))
                : null;
        if (asset.kind() != com.eypasoft.euframe.content.domain.model.MediaKind.IMAGE
                && asset.kind() != com.eypasoft.euframe.content.domain.model.MediaKind.VIDEO) return null;
        return new ContentArticleDetailView.GameMediaView(item.position(), item.label(), mapping.referencedMedia(item.assetId(), assets));
    }

    /**
     * 公开详情里资源文件取不到（资产缺失或未就绪）时跳过这一个，而不是让整页详情失败——
     * 下载区少一个文件，好过读者连游戏介绍都打不开。完整详情照样列出它（只留 id），作者与审核员看得到是哪一个出了问题。
     */
    private ContentArticleDetailView.GameReleaseView gameRelease(
            GameContent.GameRelease release, Map<Long, MediaAsset> assets, boolean complete
    ) {
        List<ContentArticleDetailView.GamePackageView> packages = release.packages().stream()
                .map(item -> {
                    MediaAsset asset = readyAsset(item.assetId(), assets);
                    if (asset == null && !complete) return null;
                    return new ContentArticleDetailView.GamePackageView(
                            id(item.id()), nullToEmpty(item.label()), item.platform(), item.architecture(), item.position(),
                            asset == null ? "" : nullToEmpty(asset.originalFilename()), mapping.referencedMedia(item.assetId(), assets)
                    );
                })
                .filter(Objects::nonNull)
                .toList();
        List<ContentArticleDetailView.GameDownloadLinkView> links = release.links().stream()
                .map(link -> new ContentArticleDetailView.GameDownloadLinkView(
                        id(link.id()), link.label(), link.platform(), host(link.url()), link.position(),
                        complete ? link.url() : null,
                        complete ? link.extractionCode() : null, link.downloadPolicy()
                ))
                .toList();
        return new ContentArticleDetailView.GameReleaseView(
                id(release.id()), nullToEmpty(release.versionName()), release.releaseDate(), nullToEmpty(release.notes()),
                release.position(), packages, links
        );
    }

    private Set<Long> collectAssetIds(ContentArticle article) {
        Set<Long> ids = new LinkedHashSet<>();
        add(ids, article.coverAssetId());
        switch (article.content()) {
            case VideoContent video -> video.episodes().forEach(episode -> {
                add(ids, episode.videoAssetId());
                add(ids, episode.posterAssetId());
                episode.subtitles().forEach(subtitle -> add(ids, subtitle.assetId()));
            });
            case MusicContent music -> music.tracks().forEach(track -> {
                add(ids, track.audioAssetId());
                add(ids, track.coverAssetId());
                track.lyrics().forEach(lyrics -> add(ids, lyrics.sourceAssetId()));
            });
            case GalleryContent gallery -> gallery.images().forEach(image -> {
                add(ids, image.imageAssetId());
                add(ids, image.thumbnailAssetId());
            });
            case GameContent game -> {
                game.releases().forEach(release -> release.packages().forEach(item -> add(ids, item.assetId())));
                game.media().forEach(item -> add(ids, item.assetId()));
            }
            case LiteratureContent ignored -> { }
        }
        return ids;
    }

    private static void add(Set<Long> ids, Long id) {
        if (id != null && id > 0) ids.add(id);
    }
}
