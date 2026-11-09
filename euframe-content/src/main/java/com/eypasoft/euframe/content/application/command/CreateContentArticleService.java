package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.CreateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.eypasoft.euframe.content.application.command.ContentInputRules.optionalText;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requiredText;
import org.springframework.cache.annotation.CacheConfig;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaKind;

/**
 * 作者创建作品，并为创建与编辑共用同一套写入校验（{@link ContentArticleWriteModelPreparer}）。
 *
 * <p>这里只管作品层面的规则：标题/简介/正文/标签/子分类/状态与幂等。
 * 各品类的组成（分集、曲目……）由对应的内容校验器负责，
 * 按密封的 {@link CreateContentArticleCommand.TypedContentCommand} 分派——新增品类漏了分支会直接编译失败。</p>
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class CreateContentArticleService implements CreateContentArticleUseCase, ContentArticleWriteModelPreparer {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    private final MediaAssetReader assetReader;
    private final CreateContentArticlePort createPort;
    private final TaxonomyCatalogPort taxonomyCatalog;
    private final RichTextSanitizerPort sanitizer;
    private final RuntimeSettingsProvider runtimeSettings;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final VideoContentPreparer video = new VideoContentPreparer();
    private final MusicContentPreparer music = new MusicContentPreparer();
    private final GalleryContentPreparer gallery = new GalleryContentPreparer();
    private final GameContentPreparer game;
    private final LiteratureContentPreparer literature;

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
        this.game = new GameContentPreparer(runtimeSettings);
        this.literature = new LiteratureContentPreparer(sanitizer);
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

        ArticleStatus effectiveStatus = effectiveStatus(command.status());
        Instant publishedAt = effectiveStatus == ArticleStatus.PUBLISHED ? clock.instant() : null;
        ContentArticleWriteModel model = prepareForWrite(command, actorId, effectiveStatus, publishedAt, ExistingContent.NONE);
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
            ExistingContent existing
    ) {
        boolean submission = effectiveStatus != ArticleStatus.DRAFT;
        String title = requiredText(command.title(), "标题", 200);
        String summary = optionalText(command.summary(), 500);
        String slug = normalizeSlug(command.slug());
        List<String> tags = normalizeTags(command.tags());
        String bodyHtml = sanitizer.sanitize(command.bodyHtml());
        RichTextSanitizerPort.EmbeddedImages bodyImages = sanitizer.embeddedImages(bodyHtml);
        ArticleVisibility visibility = command.visibility() == null ? ArticleVisibility.PUBLIC : command.visibility();
        ContentRating rating = command.rating() == null ? ContentRating.GENERAL : command.rating();

        // 章节正文要先净化才知道里面有哪些插图，插图与作品的其它资产一起批量读出
        LiteratureContentPreparer.SanitizedChapters chapters = command.content()
                instanceof CreateContentArticleCommand.LiteratureCommand literatureCommand
                ? literature.sanitize(literatureCommand) : null;
        ReferencedAssets assets = new ReferencedAssets(
                assetReader.findAllById(collectAssetIds(command, bodyImages, chapters)), actorId, existing.downloadAssetIds()
        );
        assets.optional(command.coverAssetId(), MediaKind.IMAGE, "文章封面");
        bodyImages.siteAssetIds().forEach(id -> assets.require(id, MediaKind.IMAGE, "正文图片"));
        ContentPreparation preparation = new ContentPreparation(submission, existing.exists(), assets, bodyImages);
        ContentArticleWriteModel.TypedContentWriteModel typedContent = switch (command.content()) {
            case CreateContentArticleCommand.VideoCommand videoCommand -> video.prepare(videoCommand, preparation);
            case CreateContentArticleCommand.MusicCommand musicCommand -> music.prepare(musicCommand, preparation);
            case CreateContentArticleCommand.GalleryCommand galleryCommand -> gallery.prepare(galleryCommand, preparation);
            case CreateContentArticleCommand.GameCommand gameCommand -> game.prepare(gameCommand, preparation);
            case CreateContentArticleCommand.LiteratureCommand ignored ->
                    literature.prepare(chapters, preparation, existing.blankChapterIds());
        };

        List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy = resolveTaxonomy(command.type(), command.taxonomyTermIds());

        return new ContentArticleWriteModel(
                command.type(), effectiveStatus, visibility, slug, title, summary, bodyHtml, bodyImages.siteAssetIds(),
                command.coverAssetId(), rating, publishedAt, tags, taxonomy, typedContent,
                prepareDownloads(command.downloads(), assets)
        );
    }

    private ContentDownloadSettings prepareDownloads(
            ContentDownloadSettings settings, ReferencedAssets assets) {
        if (settings == null) return null;
        if (settings.resources().size() > 1000) throw new BusinessException("每篇作品最多配置 1000 个下载文件");
        Set<Long> seen = new java.util.HashSet<>();
        for (var resource : settings.resources()) {
            if (!seen.add(resource.assetId())) throw new BusinessException("同一个文件只能配置一条下载规则");
            assets.require(resource.assetId(), java.util.EnumSet.allOf(MediaKind.class), "Download resource");
        }
        return settings;
    }

    private Set<Long> collectAssetIds(
            CreateContentArticleCommand command, RichTextSanitizerPort.EmbeddedImages bodyImages,
            LiteratureContentPreparer.SanitizedChapters chapters
    ) {
        Set<Long> ids = new LinkedHashSet<>();
        ReferencedAssets.collect(ids, command.coverAssetId());
        ids.addAll(bodyImages.siteAssetIds());
        switch (command.content()) {
            case CreateContentArticleCommand.VideoCommand videoCommand -> video.collectAssetIds(videoCommand, ids);
            case CreateContentArticleCommand.MusicCommand musicCommand -> music.collectAssetIds(musicCommand, ids);
            case CreateContentArticleCommand.GalleryCommand galleryCommand -> gallery.collectAssetIds(galleryCommand, ids);
            case CreateContentArticleCommand.GameCommand gameCommand -> game.collectAssetIds(gameCommand, ids);
            case CreateContentArticleCommand.LiteratureCommand ignored -> chapters.collectAssetIds(ids);
        }
        if (command.downloads() != null) command.downloads().resources().forEach(resource ->
                ReferencedAssets.collect(ids, resource.assetId()));
        return ids;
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
}
