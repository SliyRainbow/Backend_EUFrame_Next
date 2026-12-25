package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.domain.model.ContentArticle;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.GameContent;
import com.eypasoft.euframe.content.domain.model.LiteratureContent;
import com.eypasoft.euframe.content.domain.model.LiteratureWordCount;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.eypasoft.euframe.content.application.query.DetailViewMapping.host;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.id;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.nullToEmpty;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.optionalId;
import static com.eypasoft.euframe.content.application.query.DetailViewMapping.readyAsset;

/**
 * 把修订稿里的作品（作者的写入命令）组装成与作品详情同一结构的视图：作者的编辑器照常回填，审核台照常预览。
 *
 * <p>作品本身的身份与统计（id、作者、状态、发布时间、版本、浏览点赞）取自线上作品，内容取自修订稿。
 * 修订稿里新加的子项还没有 id（落到作品上才有），视图里为 null；
 * 修订稿里改过的章节带着正文（那一版还不在章节表里，没法按章加载），字数按那一版现算，其余章节沿用线上的字数与发布时间。
 * 网盘链接带完整地址与提取码：只有作者本人与审核员看得到修订稿。</p>
 */
@Component
public class ArticleRevisionViewAssembler {

    private final MediaAssetReader assetReader;
    private final TaxonomyCatalogPort taxonomyCatalog;
    private final RichTextSanitizerPort sanitizer;
    private final LiteratureChapterReader chapterReader;
    private final DetailViewMapping mapping;

    @Autowired
    public ArticleRevisionViewAssembler(
            MediaAssetReader assetReader,
            MediaDeliveryPort mediaDelivery,
            TaxonomyCatalogPort taxonomyCatalog,
            RichTextSanitizerPort sanitizer,
            LiteratureChapterReader chapterReader
    ) {
        this.assetReader = assetReader;
        this.taxonomyCatalog = taxonomyCatalog;
        this.sanitizer = sanitizer;
        this.chapterReader = chapterReader;
        this.mapping = new DetailViewMapping(mediaDelivery);
    }

    public ArticleRevisionViewAssembler(
            MediaAssetReader assetReader,
            MediaDeliveryPort mediaDelivery,
            TaxonomyCatalogPort taxonomyCatalog,
            RichTextSanitizerPort sanitizer
    ) {
        this(assetReader, mediaDelivery, taxonomyCatalog, sanitizer, null);
    }

    /**
     * @param author    线上作品的作者视图（与作品详情同一份）
     * @param revisedAt 修订稿最后保存的时间，作为视图的更新时间
     */
    public ContentArticleDetailView assemble(
            ContentArticle live, CreateContentArticleCommand proposed, ContentArticleDetailView.AuthorView author,
            Instant revisedAt
    ) {
        var downloads = proposed.downloads() == null ? live.downloads() : proposed.downloads();
        Map<Long, MediaAsset> assets = assetReader.findAllById(DownloadViewMapping.includeAssets(assetIds(live, proposed), downloads));
        return new ContentArticleDetailView(
                id(live.id()), id(live.authorId()), live.type(), live.status(),
                proposed.visibility() == null ? live.visibility() : proposed.visibility(),
                proposed.title(), nullToEmpty(proposed.summary()), nullToEmpty(proposed.bodyHtml()),
                proposed.rating() == null ? live.rating() : proposed.rating(),
                live.publishedAt(), revisedAt, live.version(), proposed.tags(),
                taxonomy(live, proposed.taxonomyTermIds()), mapping.referencedMedia(proposed.coverAssetId(), assets), author,
                new ContentArticleDetailView.StatisticsView(live.statistics().views(), live.statistics().likes(),
                        live.statistics().comments(), live.statistics().favorites()),
                typedContent(live, proposed.content(), assets), DownloadViewMapping.assemble(downloads, assets)
        );
    }

    /** 修订稿选的子分类按目录解析成名称（含已停用的，照样显示出来让审核员看到）；目录里已没有的跳过 */
    private List<ContentArticleDetailView.TaxonomyView> taxonomy(ContentArticle live, List<Long> termIds) {
        if (termIds.isEmpty()) return List.of();
        Map<Long, ContentArticleDetailView.TaxonomyView> byTerm = new HashMap<>();
        for (var term : taxonomyCatalog.findCatalog(live.type(), false).terms()) {
            byTerm.put(term.id(), new ContentArticleDetailView.TaxonomyView(
                    id(term.id()), term.key(), term.nameZh(), term.nameEn()
            ));
        }
        return termIds.stream().map(byTerm::get).filter(Objects::nonNull).toList();
    }

    private ContentArticleDetailView.TypedContentView typedContent(
            ContentArticle live, CreateContentArticleCommand.TypedContentCommand content, Map<Long, MediaAsset> assets
    ) {
        return switch (content) {
            case CreateContentArticleCommand.VideoCommand video -> new ContentArticleDetailView.VideoContentView(
                    "VIDEO", video.episodes().stream().map(episode -> new ContentArticleDetailView.VideoEpisodeView(
                            optionalId(episode.episodeId()), episode.title(), episode.position(),
                            mapping.referencedMedia(episode.videoAssetId(), assets),
                            mapping.referencedMedia(episode.posterAssetId(), assets),
                            episode.subtitles().stream().map(subtitle -> new ContentArticleDetailView.VideoSubtitleView(
                                    optionalId(subtitle.subtitleId()), subtitle.languageTag(),
                                    subtitle.label() == null ? subtitle.languageTag() : subtitle.label(), subtitle.format(),
                                    subtitle.defaultSubtitle(), subtitle.position(),
                                    mapping.referencedMedia(subtitle.assetId(), assets)
                            )).toList()
                    )).toList()
            );
            case CreateContentArticleCommand.MusicCommand music -> new ContentArticleDetailView.MusicContentView(
                    "MUSIC", nullToEmpty(music.albumTitle()), nullToEmpty(music.albumArtist()), music.releaseDate(),
                    music.tracks().stream().map(track -> new ContentArticleDetailView.MusicTrackView(
                            optionalId(track.trackId()), track.title(), nullToEmpty(track.artist()), track.discNumber(),
                            track.trackNumber(), track.position(), mapping.referencedMedia(track.audioAssetId(), assets),
                            mapping.referencedMedia(track.coverAssetId(), assets),
                            track.lyrics().stream().map(lyrics -> new ContentArticleDetailView.MusicLyricsView(
                                    optionalId(lyrics.lyricsId()), lyrics.languageTag(), lyrics.format(), lyrics.contentText(),
                                    mapping.referencedMedia(lyrics.sourceAssetId(), assets), lyrics.offsetMs(),
                                    lyrics.defaultLyrics()
                            )).toList()
                    )).toList()
            );
            case CreateContentArticleCommand.GalleryCommand gallery -> new ContentArticleDetailView.GalleryContentView(
                    "GALLERY", (gallery.layout() == null ? GalleryLayout.MASONRY : gallery.layout()).name(),
                    gallery.images().stream().map(image -> new ContentArticleDetailView.GalleryImageView(
                            optionalId(image.imageId()), image.position(), nullToEmpty(image.title()),
                            nullToEmpty(image.caption()), nullToEmpty(image.altText()),
                            mapping.referencedMedia(image.imageAssetId(), assets), null
                    )).toList()
            );
            case CreateContentArticleCommand.GameCommand game -> new ContentArticleDetailView.GameContentView(
                    "GAME", nullToEmpty(game.developer()), nullToEmpty(game.engine()), game.releaseDate(),
                    game.releases().stream().map(release -> new ContentArticleDetailView.GameReleaseView(
                            optionalId(release.releaseId()), nullToEmpty(release.versionName()), release.releaseDate(),
                            nullToEmpty(release.notes()), release.position(),
                            release.packages().stream().map(item -> {
                                MediaAsset asset = readyAsset(item.assetId(), assets);
                                return new ContentArticleDetailView.GamePackageView(
                                        optionalId(item.packageId()), nullToEmpty(item.label()), item.platform(),
                                        item.architecture(), item.position(),
                                        asset == null ? "" : nullToEmpty(asset.originalFilename()),
                                        mapping.referencedMedia(item.assetId(), assets)
                                );
                            }).toList(),
                            release.links().stream().map(link -> new ContentArticleDetailView.GameDownloadLinkView(
                                    optionalId(link.linkId()), link.label(), link.platform(), host(link.url()),
                                    link.position(), link.url(), link.extractionCode(), link.downloadPolicy()
                            )).toList()
                    )).toList(),
                    gameMedia(live, game, assets)
            );
            case CreateContentArticleCommand.LiteratureCommand literature -> literature(live, literature);
        };
    }

    private ContentArticleDetailView.LiteratureContentView literature(
            ContentArticle live, CreateContentArticleCommand.LiteratureCommand proposed
    ) {
        Map<Long, LiteratureContent.Chapter> liveChapters = live.content() instanceof LiteratureContent current
                ? current.chapters().stream().collect(Collectors.toMap(LiteratureContent.Chapter::id, Function.identity()))
                : Map.of();
        Map<Long, String> liveBodies = loadLiveChapterBodies(live.id(), proposed, liveChapters);
        List<ContentArticleDetailView.LiteratureChapterView> chapters = new ArrayList<>(proposed.chapters().size());
        int words = 0;
        for (int position = 0; position < proposed.chapters().size(); position++) {
            CreateContentArticleCommand.LiteratureChapterCommand chapter = proposed.chapters().get(position);
            LiteratureContent.Chapter current = chapter.chapterId() == null ? null : liveChapters.get(chapter.chapterId());
            String effectiveBodyHtml = chapter.bodyHtml();
            Integer calculatedWords = null;
            if (effectiveBodyHtml != null) {
                RichTextSanitizerPort.SanitizedBody sanitized = sanitizer.sanitizeBody(effectiveBodyHtml);
                String liveBody = chapter.chapterId() == null ? null : liveBodies.get(chapter.chapterId());
                if (liveBody != null && (Objects.equals(liveBody, effectiveBodyHtml) || Objects.equals(liveBody, sanitized.html()))) {
                    effectiveBodyHtml = null;
                } else {
                    calculatedWords = LiteratureWordCount.of(sanitized.plainText());
                }
            }
            int wordCount = calculatedWords != null
                    ? calculatedWords
                    : current == null ? 0 : current.wordCount();
            words += wordCount;
            chapters.add(new ContentArticleDetailView.LiteratureChapterView(
                    optionalId(chapter.chapterId()), chapter.title(), position, wordCount,
                    current == null ? null : current.publishedAt(), effectiveBodyHtml
            ));
        }
        return new ContentArticleDetailView.LiteratureContentView(
                "LITERATURE", words, (int) Math.ceil(words / 500.0), chapters
        );
    }

    private Map<Long, String> loadLiveChapterBodies(
            long articleId,
            CreateContentArticleCommand.LiteratureCommand proposed,
            Map<Long, LiteratureContent.Chapter> liveChapters
    ) {
        if (chapterReader == null || liveChapters.isEmpty()) return Map.of();
        List<Long> candidateIds = proposed.chapters().stream()
                .filter(ch -> ch.chapterId() != null && ch.bodyHtml() != null && liveChapters.containsKey(ch.chapterId()))
                .map(CreateContentArticleCommand.LiteratureChapterCommand::chapterId)
                .distinct()
                .toList();
        if (candidateIds.isEmpty()) return Map.of();
        Map<Long, String> bodies = new HashMap<>();
        for (LiteratureChapterView.ChapterBody item : chapterReader.findBodies(articleId, candidateIds)) {
            bodies.put(Long.parseLong(item.id()), item.bodyHtml());
        }
        return bodies;
    }

    private List<ContentArticleDetailView.GameMediaView> gameMedia(
            ContentArticle live, CreateContentArticleCommand.GameCommand proposed, Map<Long, MediaAsset> assets
    ) {
        if (proposed.media() != null) {
            return proposed.media().stream()
                    .map(item -> new ContentArticleDetailView.GameMediaView(
                            item.position(), nullToEmpty(item.label()), mapping.referencedMedia(item.assetId(), assets)))
                    .toList();
        }
        if (live.content() instanceof GameContent current) {
            return current.media().stream()
                    .map(item -> new ContentArticleDetailView.GameMediaView(
                            item.position(), nullToEmpty(item.label()), mapping.referencedMedia(item.assetId(), assets)))
                    .toList();
        }
        return List.of();
    }

    private static Set<Long> assetIds(ContentArticle live, CreateContentArticleCommand proposed) {
        Set<Long> ids = new LinkedHashSet<>();
        add(ids, proposed.coverAssetId());
        switch (proposed.content()) {
            case CreateContentArticleCommand.VideoCommand video -> video.episodes().forEach(episode -> {
                add(ids, episode.videoAssetId());
                add(ids, episode.posterAssetId());
                episode.subtitles().forEach(subtitle -> add(ids, subtitle.assetId()));
            });
            case CreateContentArticleCommand.MusicCommand music -> music.tracks().forEach(track -> {
                add(ids, track.audioAssetId());
                add(ids, track.coverAssetId());
                track.lyrics().forEach(lyrics -> add(ids, lyrics.sourceAssetId()));
            });
            case CreateContentArticleCommand.GalleryCommand gallery -> gallery.images().forEach(image -> add(ids, image.imageAssetId()));
            case CreateContentArticleCommand.GameCommand game -> {
                game.releases().forEach(release -> release.packages().forEach(item -> add(ids, item.assetId())));
                if (game.media() != null) {
                    game.media().forEach(item -> add(ids, item.assetId()));
                } else if (live.content() instanceof GameContent current) {
                    current.media().forEach(item -> add(ids, item.assetId()));
                }
            }
            case CreateContentArticleCommand.LiteratureCommand ignored -> { }
        }
        return ids;
    }

    private static void add(Set<Long> ids, Long id) {
        if (id != null && id > 0) ids.add(id);
    }
}
