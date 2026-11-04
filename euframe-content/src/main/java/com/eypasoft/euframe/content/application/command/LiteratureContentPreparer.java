package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.domain.model.LiteratureWordCount;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUniqueIds;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requiredText;

/**
 * 小说章节的校验与净化。
 *
 * <p>正文要先净化才知道里面有哪些本站插图，插图又要和作品的其它资产一起批量读出来校验，所以分两步：
 * {@link #sanitize} 先把回传的正文逐章净化（每章只解析一遍，顺带取出纯文本与插图），
 * 资产读齐之后 {@link #prepare} 再逐章校验、组装写模型。</p>
 *
 * <p>没回传正文的已有章节沿用现在的正文，提交时靠调用方给出的「正文为空的已有章节」拦下空章。</p>
 */
final class LiteratureContentPreparer {

    static final int MAX_CHAPTERS = 2_000;
    static final int MAX_TITLE_LENGTH = 200;
    /** 与作品正文的上限一致；更长的内容本就该拆成几章 */
    static final int MAX_BODY_LENGTH = 500_000;

    private final RichTextSanitizerPort sanitizer;

    LiteratureContentPreparer(RichTextSanitizerPort sanitizer) {
        this.sanitizer = sanitizer;
    }

    SanitizedChapters sanitize(CreateContentArticleCommand.LiteratureCommand command) {
        List<CreateContentArticleCommand.LiteratureChapterCommand> chapters = command.chapters();
        if (chapters.size() > MAX_CHAPTERS) throw new BusinessException("一部作品最多 " + MAX_CHAPTERS + " 章");
        List<RichTextSanitizerPort.SanitizedBody> bodies = new ArrayList<>(chapters.size());
        for (int index = 0; index < chapters.size(); index++) {
            String bodyHtml = chapters.get(index).bodyHtml();
            if (bodyHtml != null && bodyHtml.length() > MAX_BODY_LENGTH) {
                throw new BusinessException(label(index) + "正文超过 50 万字符，请拆成几章");
            }
            bodies.add(bodyHtml == null ? null : sanitizer.sanitizeBody(bodyHtml));
        }
        return new SanitizedChapters(command, Collections.unmodifiableList(bodies));
    }

    /**
     * @param blankChapterIds 正文为空的已有章节；编辑已有作品时由调用方查出，创建时为空
     */
    ContentArticleWriteModel.LiteratureWriteModel prepare(
            SanitizedChapters sanitized, ContentPreparation preparation, Set<Long> blankChapterIds
    ) {
        List<CreateContentArticleCommand.LiteratureChapterCommand> chapters = sanitized.command().chapters();
        ensureUniqueIds(chapters.stream().map(CreateContentArticleCommand.LiteratureChapterCommand::chapterId).toList(), "章节 ID");
        if (preparation.submission() && chapters.isEmpty()) throw new BusinessException("请至少写好一章再提交");

        List<ContentArticleWriteModel.LiteratureChapterWriteModel> prepared = new ArrayList<>(chapters.size());
        for (int index = 0; index < chapters.size(); index++) {
            CreateContentArticleCommand.LiteratureChapterCommand chapter = chapters.get(index);
            Long chapterId = chapter.chapterId();
            if (chapterId != null && (chapterId <= 0 || !preparation.allowExistingChildIds())) {
                throw new BusinessException(label(index) + " ID 无效；新建作品不能引用已有章节");
            }
            String title = requiredText(chapter.title(), label(index) + "标题", MAX_TITLE_LENGTH);
            ContentArticleWriteModel.ChapterText text = text(sanitized.bodies().get(index), chapterId, index, title,
                    preparation, blankChapterIds);
            prepared.add(new ContentArticleWriteModel.LiteratureChapterWriteModel(chapterId, title, index, text));
        }
        return new ContentArticleWriteModel.LiteratureWriteModel(prepared);
    }

    /** @return null 表示沿用已有章节的正文 */
    private static ContentArticleWriteModel.ChapterText text(
            RichTextSanitizerPort.SanitizedBody body, Long chapterId, int index, String title,
            ContentPreparation preparation, Set<Long> blankChapterIds
    ) {
        if (body == null && chapterId != null) {
            if (preparation.submission() && blankChapterIds.contains(chapterId)) throw blankChapter(index, title);
            return null;
        }
        RichTextSanitizerPort.SanitizedBody value = body == null ? RichTextSanitizerPort.SanitizedBody.EMPTY : body;
        value.images().siteAssetIds().forEach(id -> preparation.assets().require(id, MediaKind.IMAGE, label(index) + "插图"));
        if (preparation.submission() && value.plainText().isBlank() && value.images().count() == 0) {
            throw blankChapter(index, title);
        }
        return new ContentArticleWriteModel.ChapterText(
                value.html(), value.plainText(), LiteratureWordCount.of(value.plainText()), value.images().siteAssetIds()
        );
    }

    private static BusinessException blankChapter(int index, String title) {
        return new BusinessException(label(index) + "「" + title + "」还没有正文，写好再提交");
    }

    private static String label(int index) {
        return "第 " + (index + 1) + " 章";
    }

    /**
     * 逐章净化后的正文，与命令里的章节一一对应；沿用正文的章节对应 null。
     */
    record SanitizedChapters(
            CreateContentArticleCommand.LiteratureCommand command, List<RichTextSanitizerPort.SanitizedBody> bodies
    ) {
        void collectAssetIds(Set<Long> ids) {
            for (RichTextSanitizerPort.SanitizedBody body : bodies) {
                if (body != null) ids.addAll(body.images().siteAssetIds());
            }
        }
    }
}
