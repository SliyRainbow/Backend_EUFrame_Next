package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.CreateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class CreateContentArticleService implements CreateContentArticleUseCase, ContentArticleWriteModelPreparer {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Pattern LANGUAGE_TAG = Pattern.compile("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*");

    private final MediaAssetReader assetReader;
    private final CreateContentArticlePort createPort;
    private final TaxonomyCatalogPort taxonomyCatalog;
    private final RichTextSanitizerPort sanitizer;
    private final RuntimeSettingsProvider runtimeSettings;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public CreateContentArticleService(
            MediaAssetReader assetReader,
            CreateContentArticlePort createPort,
            TaxonomyCatalogPort taxonomyCatalog,
            RichTextSanitizerPort sanitizer,
            RuntimeSettingsProvider runtimeSettings,
            ObjectMapper objectMapper
    ) {
        this(assetReader, createPort, taxonomyCatalog, sanitizer, runtimeSettings, objectMapper, Clock.systemUTC());
    }

    CreateContentArticleService(
            MediaAssetReader assetReader,
            CreateContentArticlePort createPort,
            TaxonomyCatalogPort taxonomyCatalog,
            RichTextSanitizerPort sanitizer,
            RuntimeSettingsProvider runtimeSettings,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.assetReader = assetReader;
        this.createPort = createPort;
        this.taxonomyCatalog = taxonomyCatalog;
        this.sanitizer = sanitizer;
        this.runtimeSettings = runtimeSettings;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = "content-feed", allEntries = true)
    public CreatedArticle create(UUID requestId, long actorId, CreateContentArticleCommand command) {
        if (requestId == null) throw new BusinessException("缺少幂等请求 ID");
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        Objects.requireNonNull(command, "command");
        if (command.type() == null || command.content() == null || command.type() != command.content().type()) {
            throw new BusinessException("文章类型与内容结构不一致");
        }
        if (command.type() != ArticleType.VIDEO && command.type() != ArticleType.MUSIC) {
            throw new BusinessException("当前发布接口暂只开放 VIDEO 和 MUSIC");
        }

        ArticleStatus effectiveStatus = effectiveStatus(command.status());
        Instant publishedAt = effectiveStatus == ArticleStatus.PUBLISHED ? clock.instant() : null;
        ContentArticleWriteModel model = prepareForWrite(command, actorId, effectiveStatus, publishedAt, false);
        CreateContentArticlePort.CreateResult result = createPort.create(
                requestId, actorId, requestHash(command), model
        );
        return new CreatedArticle(Long.toString(result.articleId()), result.version(), result.replayed());
    }

    @Override
    public ContentArticleWriteModel prepareForWrite(
            CreateContentArticleCommand command,
            long actorId,
            ArticleStatus effectiveStatus,
            Instant publishedAt,
            boolean allowExistingChildIds
    ) {
        boolean submission = effectiveStatus != ArticleStatus.DRAFT;
        String title = requiredText(command.title(), "标题", 200);
        String summary = optionalText(command.summary(), 500);
        String slug = normalizeSlug(command.slug());
        List<String> tags = normalizeTags(command.tags());
        String bodyHtml = sanitizer.sanitize(command.bodyHtml());
        ArticleVisibility visibility = command.visibility() == null ? ArticleVisibility.PUBLIC : command.visibility();
        ContentRating rating = command.rating() == null ? ContentRating.GENERAL : command.rating();

        Set<Long> assetIds = collectAssetIds(command);
        Map<Long, MediaAsset> assets = assetReader.findAllById(assetIds);
        validateCover(command.coverAssetId(), actorId, assets);
        ContentArticleWriteModel.TypedContentWriteModel typedContent = switch (command.content()) {
            case CreateContentArticleCommand.VideoCommand video -> prepareVideo(video, submission, actorId, assets, allowExistingChildIds);
            case CreateContentArticleCommand.MusicCommand music -> prepareMusic(music, submission, actorId, assets, allowExistingChildIds);
        };

        List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy = resolveTaxonomy(command.type(), command.taxonomyTermIds());

        return new ContentArticleWriteModel(
                command.type(), effectiveStatus, visibility, slug, title, summary, bodyHtml,
                command.coverAssetId(), rating, publishedAt, tags, taxonomy, typedContent
        );
    }

    /**
     * 把提交的子分类 term id 解析为带 dimensionId 的关联，并做应用层校验（数据库的复合外键与
     * 单选触发器是最终安全网，这里只为给出可读的错误）。只接受当前文章类型下 active 维度里的
     * active 子分类；SINGLE 维度至多一个；保序去重。
     */
    private List<ContentArticleWriteModel.TaxonomyAssignment> resolveTaxonomy(ArticleType type, List<Long> termIds) {
        if (termIds == null || termIds.isEmpty()) return List.of();
        List<Long> distinct = termIds.stream().filter(Objects::nonNull).filter(id -> id > 0).distinct().toList();
        if (distinct.isEmpty()) return List.of();
        if (distinct.size() > 64) throw new BusinessException("子分类数量超出允许范围");

        ContentTaxonomyView.Catalog catalog = taxonomyCatalog.findCatalog(type, true);
        Map<Long, ContentTaxonomyView.Dimension> dimensionByTerm = new HashMap<>();
        for (ContentTaxonomyView.Dimension dimension : catalog.dimensions()) {
            for (ContentTaxonomyView.Term term : dimension.terms()) {
                dimensionByTerm.put(term.id(), dimension);
            }
        }

        Set<Long> singleDimensionsUsed = new HashSet<>();
        List<ContentArticleWriteModel.TaxonomyAssignment> assignments = new ArrayList<>();
        int position = 0;
        for (Long termId : distinct) {
            ContentTaxonomyView.Dimension dimension = dimensionByTerm.get(termId);
            if (dimension == null) throw new BusinessException("所选子分类不属于该分区或已停用");
            if (dimension.selectionMode() == ContentTaxonomyView.SelectionMode.SINGLE
                    && !singleDimensionsUsed.add(dimension.id())) {
                throw new BusinessException("分类维度「" + dimension.nameZh() + "」只能选择一个子分类");
            }
            assignments.add(new ContentArticleWriteModel.TaxonomyAssignment(dimension.id(), termId, position++));
        }
        return assignments;
    }

    private ArticleStatus effectiveStatus(ArticleStatus requested) {
        ArticleStatus value = requested == null ? ArticleStatus.DRAFT : requested;
        if (value == ArticleStatus.DRAFT) return value;
        if (value != ArticleStatus.PUBLISHED) throw new BusinessException("创建文章时状态只能是 DRAFT 或 PUBLISHED");
        return runtimeSettings.requireReviewBeforePublish() ? ArticleStatus.IN_REVIEW : ArticleStatus.PUBLISHED;
    }

    private ContentArticleWriteModel.VideoWriteModel prepareVideo(
            CreateContentArticleCommand.VideoCommand video,
            boolean submission,
            long actorId,
            Map<Long, MediaAsset> assets,
            boolean allowExistingChildIds
    ) {
        if (submission && video.episodes().isEmpty()) throw new BusinessException("提交视频文章至少需要一个视频分集");
        ensureUnique(video.episodes().stream().map(CreateContentArticleCommand.VideoEpisodeCommand::position).toList(), "视频分集排序");
        ensureUniqueIds(video.episodes().stream().map(CreateContentArticleCommand.VideoEpisodeCommand::episodeId).toList(), "视频分集 ID");
        List<ContentArticleWriteModel.VideoEpisodeWriteModel> episodes = video.episodes().stream().map(episode -> {
            if (!allowExistingChildIds && episode.episodeId() != null) throw new BusinessException("创建文章时不能提交已有分集 ID");
            if (episode.position() < 0 || episode.position() > 1_000_000) throw new BusinessException("视频分集排序超出允许范围");
            if (episode.episodeId() != null && episode.episodeId() <= 0) throw new BusinessException("视频分集 ID 无效");
            MediaAsset source = requireAsset(episode.videoAssetId(), actorId, MediaKind.VIDEO, assets, "视频文件");
            optionalAsset(episode.posterAssetId(), actorId, MediaKind.IMAGE, assets, "视频封面");
            ensureUnique(episode.subtitles().stream().map(CreateContentArticleCommand.VideoSubtitleCommand::position).toList(), "字幕排序");
            List<ContentArticleWriteModel.VideoSubtitleWriteModel> subtitles = episode.subtitles().stream().map(subtitle -> {
                if (subtitle.position() < 0 || subtitle.position() > 1_000_000) throw new BusinessException("字幕排序超出允许范围");
                requireLanguageTag(subtitle.languageTag());
                requireAsset(subtitle.assetId(), actorId, MediaKind.SUBTITLE, assets, "字幕文件");
                return new ContentArticleWriteModel.VideoSubtitleWriteModel(
                        subtitle.assetId(), subtitle.languageTag(), optionalText(subtitle.label(), 100),
                        Objects.requireNonNull(subtitle.format(), "subtitle format"),
                        subtitle.defaultSubtitle(), subtitle.position()
                );
            }).toList();
            return new ContentArticleWriteModel.VideoEpisodeWriteModel(
                    episode.episodeId(), requiredText(episode.title(), "分集标题", 200), episode.position(), episode.videoAssetId(),
                    episode.posterAssetId(), source.durationMs(), episode.preview(), subtitles
            );
        }).toList();
        return new ContentArticleWriteModel.VideoWriteModel(episodes);
    }

    private ContentArticleWriteModel.MusicWriteModel prepareMusic(
            CreateContentArticleCommand.MusicCommand music,
            boolean submission,
            long actorId,
            Map<Long, MediaAsset> assets,
            boolean allowExistingChildIds
    ) {
        if (submission && music.tracks().isEmpty()) throw new BusinessException("提交音乐文章至少需要一个曲目");
        ensureUnique(music.tracks().stream().map(CreateContentArticleCommand.MusicTrackCommand::position).toList(), "曲目排序");
        ensureUniqueIds(music.tracks().stream().map(CreateContentArticleCommand.MusicTrackCommand::trackId).toList(), "曲目 ID");
        Set<String> discTracks = new HashSet<>();
        List<ContentArticleWriteModel.MusicTrackWriteModel> tracks = music.tracks().stream().map(track -> {
            if (!allowExistingChildIds && track.trackId() != null) throw new BusinessException("创建文章时不能提交已有曲目 ID");
            if (track.position() < 0 || track.position() > 1_000_000
                    || track.discNumber() <= 0 || track.discNumber() > 1000
                    || track.trackNumber() <= 0 || track.trackNumber() > 1000) {
                throw new BusinessException("碟号、曲号或曲目排序超出允许范围");
            }
            if (track.trackId() != null && track.trackId() <= 0) throw new BusinessException("音乐曲目 ID 无效");
            if (!discTracks.add(track.discNumber() + ":" + track.trackNumber())) {
                throw new BusinessException("同一文章内碟号和曲号不能重复");
            }
            MediaAsset source = requireAsset(track.audioAssetId(), actorId, MediaKind.AUDIO, assets, "音频文件");
            optionalAsset(track.coverAssetId(), actorId, MediaKind.IMAGE, assets, "曲目封面");
            List<ContentArticleWriteModel.MusicLyricsWriteModel> lyrics = track.lyrics().stream().map(item -> {
                requireLanguageTag(item.languageTag());
                if ((item.contentText() == null || item.contentText().isBlank()) && item.sourceAssetId() == null) {
                    throw new BusinessException("歌词必须包含正文或歌词文件");
                }
                optionalAsset(item.sourceAssetId(), actorId, MediaKind.LYRICS, assets, "歌词文件");
                return new ContentArticleWriteModel.MusicLyricsWriteModel(
                        item.languageTag(), Objects.requireNonNull(item.format(), "lyrics format"),
                        optionalText(item.contentText(), 200_000), item.sourceAssetId(), item.offsetMs(), item.defaultLyrics()
                );
            }).toList();
            return new ContentArticleWriteModel.MusicTrackWriteModel(
                    track.trackId(), requiredText(track.title(), "曲目标题", 200), optionalText(track.artist(), 200),
                    track.discNumber(), track.trackNumber(), track.position(), track.audioAssetId(),
                    track.coverAssetId(), source.durationMs(), lyrics
            );
        }).toList();
        return new ContentArticleWriteModel.MusicWriteModel(
                optionalText(music.albumTitle(), 200), optionalText(music.albumArtist(), 200), music.releaseDate(), tracks
        );
    }

    private Set<Long> collectAssetIds(CreateContentArticleCommand command) {
        Set<Long> ids = new LinkedHashSet<>();
        add(ids, command.coverAssetId());
        switch (command.content()) {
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
        }
        return ids;
    }

    private void validateCover(Long coverAssetId, long actorId, Map<Long, MediaAsset> assets) {
        optionalAsset(coverAssetId, actorId, MediaKind.IMAGE, assets, "文章封面");
    }

    private MediaAsset requireAsset(long id, long actorId, MediaKind kind, Map<Long, MediaAsset> assets, String field) {
        if (id <= 0) throw new BusinessException(field + " ID 无效");
        MediaAsset asset = assets.get(id);
        if (asset == null) throw new BusinessException(field + "不存在");
        if (asset.ownerId() != actorId) throw new BusinessException(403, field + "不属于当前用户");
        if (asset.status() != MediaAssetStatus.READY) throw new BusinessException(field + "尚未处理完成");
        if (asset.kind() != kind) throw new BusinessException(field + "类型不正确，需要 " + kind);
        return asset;
    }

    private void optionalAsset(Long id, long actorId, MediaKind kind, Map<Long, MediaAsset> assets, String field) {
        if (id != null) requireAsset(id, actorId, kind, assets, field);
    }

    private String requestHash(CreateContentArticleCommand command) {
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(command);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (JsonProcessingException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Unable to calculate article request hash", exception);
        }
    }

    private static String normalizeSlug(String value) {
        String slug = optionalText(value, 200);
        if (slug == null) return null;
        slug = slug.toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(slug).matches()) throw new BusinessException("slug 只能包含小写字母、数字和单个连字符");
        return slug;
    }

    private static List<String> normalizeTags(List<String> values) {
        if (values == null) return List.of();
        List<String> tags = values.stream().filter(Objects::nonNull).map(String::trim)
                .filter(value -> !value.isEmpty()).distinct().toList();
        if (tags.size() > 30) throw new BusinessException("标签数量不能超过 30 个");
        for (String tag : tags) if (tag.length() > 60) throw new BusinessException("单个标签不能超过 60 字");
        return tags;
    }

    private static String requiredText(String value, String field, int maxLength) {
        String normalized = optionalText(value, maxLength);
        if (normalized == null) throw new BusinessException(field + "不能为空");
        return normalized;
    }

    private static String optionalText(String value, int maxLength) {
        if (value == null) return null;
        String normalized = value.trim();
        if (normalized.isEmpty()) return null;
        if (normalized.length() > maxLength) throw new BusinessException("文本长度超过 " + maxLength + " 字");
        return normalized;
    }

    private static void requireLanguageTag(String languageTag) {
        if (languageTag == null || !LANGUAGE_TAG.matcher(languageTag).matches()) {
            throw new BusinessException("语言标签格式不正确");
        }
    }

    private static void ensureUnique(List<Integer> positions, String field) {
        if (positions.stream().distinct().count() != positions.size()) throw new BusinessException(field + "不能重复");
    }

    private static void ensureUniqueIds(List<Long> ids, String field) {
        List<Long> nonNull = ids.stream().filter(Objects::nonNull).toList();
        if (nonNull.stream().distinct().count() != nonNull.size()) throw new BusinessException(field + "不能重复");
    }

    private static void add(Set<Long> values, Long id) {
        if (id != null && id > 0) values.add(id);
    }
}
