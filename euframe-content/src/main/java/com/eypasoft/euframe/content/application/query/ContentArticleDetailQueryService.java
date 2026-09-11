package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.in.GetContentArticleDetailUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.Cacheable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ContentArticleDetailQueryService implements GetContentArticleDetailUseCase {

    private final ContentArticleReader articleReader;
    private final MediaAssetReader assetReader;
    private final MediaDeliveryPort mediaDelivery;
    private final ArticleTaxonomyReader taxonomyReader;
    private final Optional<ArticleAuthorPort> authorPort;

    public ContentArticleDetailQueryService(
            ContentArticleReader articleReader,
            MediaAssetReader assetReader,
            MediaDeliveryPort mediaDelivery,
            ArticleTaxonomyReader taxonomyReader,
            Optional<ArticleAuthorPort> authorPort
    ) {
        this.articleReader = articleReader;
        this.assetReader = assetReader;
        this.mediaDelivery = mediaDelivery;
        this.taxonomyReader = taxonomyReader;
        this.authorPort = authorPort;
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "content-article", key = "#articleId", sync = true)
    public Optional<ContentArticleDetailView> getPublicDetail(long articleId) {
        return articleReader.findById(articleId)
                .filter(this::isPubliclyReadable)
                .map(this::assemble);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContentArticleDetailView> getEditableDetail(long articleId, long actorId) {
        if (articleId <= 0 || actorId <= 0) return Optional.empty();
        return articleReader.findById(articleId)
                .filter(article -> article.authorId() == actorId)
                .map(this::assemble);
    }

    private boolean isPubliclyReadable(ContentArticle article) {
        return article.status() == ArticleStatus.PUBLISHED
                && (article.visibility() == ArticleVisibility.PUBLIC || article.visibility() == ArticleVisibility.UNLISTED);
    }

    private ContentArticleDetailView assemble(ContentArticle article) {
        Map<Long, MediaAsset> assets = assetReader.findAllById(collectAssetIds(article));
        ContentArticleDetailView.AuthorView author = authorPort
                .flatMap(port -> port.findById(article.authorId()))
                .map(value -> new ContentArticleDetailView.AuthorView(
                        id(value.id()), value.displayName(), value.avatarUrl() == null ? "" : value.avatarUrl()
                ))
                .orElse(null);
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
                taxonomy, optionalMedia(article.coverAssetId(), assets), author,
                new ContentArticleDetailView.StatisticsView(
                        statistics.views(), statistics.likes(), statistics.comments(), statistics.favorites()
                ),
                typedContent(article.content(), assets)
        );
    }

    private ContentArticleDetailView.TypedContentView typedContent(ArticleContent content, Map<Long, MediaAsset> assets) {
        return switch (content) {
            case VideoContent video -> new ContentArticleDetailView.VideoContentView(
                    "VIDEO",
                    video.episodes().stream().map(episode -> new ContentArticleDetailView.VideoEpisodeView(
                            id(episode.id()), episode.title(), episode.position(), episode.preview(),
                            requiredMedia(episode.videoAssetId(), assets), optionalMedia(episode.posterAssetId(), assets),
                            episode.subtitles().stream().map(subtitle -> new ContentArticleDetailView.VideoSubtitleView(
                                    id(subtitle.id()), subtitle.languageTag(),
                                    subtitle.label() == null ? subtitle.languageTag() : subtitle.label(), subtitle.format(),
                                    subtitle.defaultSubtitle(), subtitle.position(), requiredMedia(subtitle.assetId(), assets)
                            )).toList()
                    )).toList()
            );
            case MusicContent music -> new ContentArticleDetailView.MusicContentView(
                    "MUSIC", nullToEmpty(music.albumTitle()), nullToEmpty(music.albumArtist()), music.releaseDate(),
                    music.tracks().stream().map(track -> new ContentArticleDetailView.MusicTrackView(
                            id(track.id()), track.title(), nullToEmpty(track.artist()), track.discNumber(),
                            track.trackNumber(), track.position(), requiredMedia(track.audioAssetId(), assets),
                            optionalMedia(track.coverAssetId(), assets),
                            track.lyrics().stream().map(lyrics -> new ContentArticleDetailView.MusicLyricsView(
                                    id(lyrics.id()), lyrics.languageTag(), lyrics.format(), lyrics.contentText(),
                                    optionalMedia(lyrics.sourceAssetId(), assets), lyrics.offsetMs(), lyrics.defaultLyrics()
                            )).toList()
                    )).toList()
            );
            case LiteratureContent literature -> new ContentArticleDetailView.LiteratureContentView(
                    "LITERATURE", literature.wordCount(), literature.readingMinutes()
            );
            case GalleryContent gallery -> new ContentArticleDetailView.GalleryContentView(
                    "GALLERY", gallery.layoutStyle(), gallery.images().stream().map(image -> new ContentArticleDetailView.GalleryImageView(
                            id(image.id()), image.position(), nullToEmpty(image.title()), nullToEmpty(image.caption()),
                            nullToEmpty(image.altText()), requiredMedia(image.imageAssetId(), assets),
                            optionalMedia(image.thumbnailAssetId(), assets)
                    )).toList()
            );
            case GameContent game -> new ContentArticleDetailView.GameContentView(
                    "GAME", nullToEmpty(game.developer()), nullToEmpty(game.engine()), game.releaseDate(),
                    game.packages().stream().map(item -> new ContentArticleDetailView.GamePackageView(
                            id(item.id()), item.platform(), item.architecture(), nullToEmpty(item.versionName()),
                            item.position(), requiredMedia(item.assetId(), assets)
                    )).toList()
            );
        };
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
            case GameContent game -> game.packages().forEach(item -> add(ids, item.assetId()));
            case LiteratureContent ignored -> { }
        }
        return ids;
    }

    private ContentArticleDetailView.MediaSourceView requiredMedia(long assetId, Map<Long, MediaAsset> assets) {
        MediaAsset asset = assets.get(assetId);
        if (asset == null) throw new IllegalStateException("Required media asset " + assetId + " does not exist");
        if (asset.status() != MediaAssetStatus.READY) {
            throw new IllegalStateException("Required media asset " + assetId + " is not ready");
        }
        return media(asset);
    }

    private ContentArticleDetailView.MediaSourceView optionalMedia(Long assetId, Map<Long, MediaAsset> assets) {
        if (assetId == null) return null;
        MediaAsset asset = assets.get(assetId);
        return asset == null || asset.status() != MediaAssetStatus.READY ? null : media(asset);
    }

    private ContentArticleDetailView.MediaSourceView media(MediaAsset asset) {
        return new ContentArticleDetailView.MediaSourceView(
                id(asset.id()), mediaDelivery.publicUrl(asset), asset.mimeType(), asset.byteSize(),
                asset.durationMs(), asset.width(), asset.height()
        );
    }

    private static void add(Set<Long> ids, Long id) {
        if (id != null && id > 0) ids.add(id);
    }

    private static String id(long id) {
        return Long.toString(id);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
