package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 修订稿里存的那一份作品：作者的写入命令，存之前整理两步。
 */
final class ArticleRevisionContent {

    private ArticleRevisionContent() {
    }

    /**
     * 编辑器按需加载章节正文，作者没打开过的章节不回传正文。对修订稿来说「没回传」指的是作者上次看到的那一版：
     * 修订稿里已经改过的章节沿用修订稿里的正文，修订稿里也没改过的才沿用线上正文。
     */
    static CreateContentArticleCommand carryOverChapterBodies(
            CreateContentArticleCommand incoming, CreateContentArticleCommand stored
    ) {
        if (!(incoming.content() instanceof CreateContentArticleCommand.LiteratureCommand literature)
                || !(stored.content() instanceof CreateContentArticleCommand.LiteratureCommand storedLiterature)) {
            return incoming;
        }
        Map<Long, String> storedBodies = new HashMap<>();
        for (CreateContentArticleCommand.LiteratureChapterCommand chapter : storedLiterature.chapters()) {
            if (chapter.chapterId() != null && chapter.bodyHtml() != null) storedBodies.put(chapter.chapterId(), chapter.bodyHtml());
        }
        if (storedBodies.isEmpty()) return incoming;
        List<CreateContentArticleCommand.LiteratureChapterCommand> chapters = literature.chapters().stream()
                .map(chapter -> chapter.bodyHtml() != null || chapter.chapterId() == null ? chapter
                        : new CreateContentArticleCommand.LiteratureChapterCommand(
                                chapter.chapterId(), chapter.title(), storedBodies.get(chapter.chapterId())))
                .toList();
        return withContent(incoming, new CreateContentArticleCommand.LiteratureCommand(chapters));
    }

    /**
     * 校验通过后存进修订稿的样子：富文本换成净化后的版本（审核台直接渲染它），标题、标签等换成规范化后的值；
     * 若已有章节仅在编辑器中被点开加载过而正文与线上版本完全一致，将其正文回退为 {@code null}，避免审核台误报「正文修改」。
     */
    static CreateContentArticleCommand normalized(CreateContentArticleCommand command, ContentArticleWriteModel model) {
        return normalized(command, model, Map.of());
    }

    static CreateContentArticleCommand normalized(
            CreateContentArticleCommand command,
            ContentArticleWriteModel model,
            Map<Long, String> liveChapterBodies
    ) {
        CreateContentArticleCommand.TypedContentCommand content = command.content();
        if (content instanceof CreateContentArticleCommand.LiteratureCommand
                && model.content() instanceof ContentArticleWriteModel.LiteratureWriteModel prepared) {
            List<CreateContentArticleCommand.LiteratureChapterCommand> chapters = new ArrayList<>(prepared.chapters().size());
            for (ContentArticleWriteModel.LiteratureChapterWriteModel chapter : prepared.chapters()) {
                String sanitizedBody = chapter.text() == null ? null : chapter.text().sanitizedBodyHtml();
                if (chapter.chapterId() != null && sanitizedBody != null
                        && Objects.equals(liveChapterBodies.get(chapter.chapterId()), sanitizedBody)) {
                    sanitizedBody = null;
                }
                chapters.add(new CreateContentArticleCommand.LiteratureChapterCommand(
                        chapter.chapterId(), chapter.title(), sanitizedBody
                ));
            }
            content = new CreateContentArticleCommand.LiteratureCommand(chapters);
        }
        return new CreateContentArticleCommand(
                command.type(), null, model.visibility(), model.title(), model.summary(),
                model.sanitizedBodyHtml(), model.coverAssetId(), model.rating(), model.tags(),
                model.taxonomy().stream().map(ContentArticleWriteModel.TaxonomyAssignment::termId).toList(), content, model.downloads()
        );
    }

    /**
     * 收集已持久化修订稿中引用的全部站内媒体资产 ID（含审核员在修订稿中补充/替换的图片或文件），
     * 以便修订稿审核通过或作者后续继续编辑时保留合法引用。
     */
    static Set<Long> referencedAssetIds(CreateContentArticleCommand command, RichTextSanitizerPort sanitizer) {
        if (command == null) return Set.of();
        Set<Long> ids = new LinkedHashSet<>();
        addPositive(ids, command.coverAssetId());
        if (command.downloads() != null && command.downloads().resources() != null) {
            for (ContentDownloadSettings.Resource resource : command.downloads().resources()) {
                if (resource != null) addPositive(ids, resource.assetId());
            }
        }
        if (sanitizer != null && command.bodyHtml() != null && !command.bodyHtml().isBlank()) {
            ids.addAll(sanitizer.embeddedImages(command.bodyHtml()).siteAssetIds());
        }
        if (command.content() != null) {
            switch (command.content()) {
                case CreateContentArticleCommand.VideoCommand video -> video.episodes().forEach(episode -> {
                    addPositive(ids, episode.videoAssetId());
                    addPositive(ids, episode.posterAssetId());
                    episode.subtitles().forEach(subtitle -> addPositive(ids, subtitle.assetId()));
                });
                case CreateContentArticleCommand.MusicCommand music -> music.tracks().forEach(track -> {
                    addPositive(ids, track.audioAssetId());
                    addPositive(ids, track.coverAssetId());
                    track.lyrics().forEach(lyrics -> addPositive(ids, lyrics.sourceAssetId()));
                });
                case CreateContentArticleCommand.GalleryCommand gallery ->
                        gallery.images().forEach(image -> addPositive(ids, image.imageAssetId()));
                case CreateContentArticleCommand.GameCommand game -> {
                    game.releases().forEach(release -> release.packages().forEach(pkg -> addPositive(ids, pkg.assetId())));
                    if (game.media() != null) {
                        game.media().forEach(media -> addPositive(ids, media.assetId()));
                    }
                }
                case CreateContentArticleCommand.LiteratureCommand literature -> {
                    if (sanitizer != null) {
                        for (CreateContentArticleCommand.LiteratureChapterCommand chapter : literature.chapters()) {
                            if (chapter.bodyHtml() != null && !chapter.bodyHtml().isBlank()) {
                                ids.addAll(sanitizer.embeddedImages(chapter.bodyHtml()).siteAssetIds());
                            }
                        }
                    }
                }
            }
        }
        return Set.copyOf(ids);
    }

    private static void addPositive(Set<Long> ids, Long id) {
        if (id != null && id > 0) ids.add(id);
    }

    private static CreateContentArticleCommand withContent(
            CreateContentArticleCommand command, CreateContentArticleCommand.TypedContentCommand content
    ) {
        return new CreateContentArticleCommand(
                command.type(), command.status(), command.visibility(), command.title(), command.summary(),
                command.bodyHtml(), command.coverAssetId(), command.rating(), command.tags(), command.taxonomyTermIds(),
                content, command.downloads()
        );
    }
}
