package com.eypasoft.euframe.content.application.command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
     * 状态不存——修订稿的状态单独记。其余品类内容原样保存，修订稿生效时整份再校验一遍。
     */
    static CreateContentArticleCommand normalized(CreateContentArticleCommand command, ContentArticleWriteModel model) {
        CreateContentArticleCommand.TypedContentCommand content = command.content();
        if (content instanceof CreateContentArticleCommand.LiteratureCommand
                && model.content() instanceof ContentArticleWriteModel.LiteratureWriteModel prepared) {
            List<CreateContentArticleCommand.LiteratureChapterCommand> chapters = new ArrayList<>(prepared.chapters().size());
            for (ContentArticleWriteModel.LiteratureChapterWriteModel chapter : prepared.chapters()) {
                chapters.add(new CreateContentArticleCommand.LiteratureChapterCommand(
                        chapter.chapterId(), chapter.title(),
                        chapter.text() == null ? null : chapter.text().sanitizedBodyHtml()
                ));
            }
            content = new CreateContentArticleCommand.LiteratureCommand(chapters);
        }
        return new CreateContentArticleCommand(
                command.type(), null, model.visibility(), model.slug(), model.title(), model.summary(),
                model.sanitizedBodyHtml(), model.coverAssetId(), model.rating(), model.tags(),
                model.taxonomy().stream().map(ContentArticleWriteModel.TaxonomyAssignment::termId).toList(), content, model.downloads()
        );
    }

    private static CreateContentArticleCommand withContent(
            CreateContentArticleCommand command, CreateContentArticleCommand.TypedContentCommand content
    ) {
        return new CreateContentArticleCommand(
                command.type(), command.status(), command.visibility(), command.slug(), command.title(), command.summary(),
                command.bodyHtml(), command.coverAssetId(), command.rating(), command.tags(), command.taxonomyTermIds(),
                content, command.downloads()
        );
    }
}
