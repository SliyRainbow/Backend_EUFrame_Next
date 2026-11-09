package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.ArticleStatus;

import java.time.Instant;
import java.util.Set;

/**
 * 作者写入（创建、编辑、修订稿生效）共用的一套校验：同一份命令无论落到作品上还是存进修订稿，口径都一样。
 */
public interface ContentArticleWriteModelPreparer {

    /**
     * @param effectiveStatus 写入后作品（或修订稿）所处的状态；不是草稿就按提交的规则校验
     * @param existing        编辑已有作品时它现在的情况；创建作品时为 {@link ExistingContent#NONE}
     */
    ContentArticleWriteModel prepareForWrite(
            CreateContentArticleCommand command,
            long actorId,
            ArticleStatus effectiveStatus,
            Instant publishedAt,
            ExistingContent existing
    );

    /**
     * 写入校验要知道的作品现状。
     *
     * @param exists          是否编辑已有作品：只有编辑时子项才能沿用已有 id
     * @param blankChapterIds 小说里正文为空的已有章节：这些章节没回传正文就去提交，要在这里拦下
     */
    record ExistingContent(boolean exists, Set<Long> blankChapterIds, Set<Long> downloadAssetIds) {
        public static final ExistingContent NONE = new ExistingContent(false, Set.of(), Set.of());

        public ExistingContent {
            downloadAssetIds = Set.copyOf(downloadAssetIds);
            blankChapterIds = Set.copyOf(blankChapterIds);
        }

        public static ExistingContent of(Set<Long> blankChapterIds, Set<Long> downloadAssetIds) {
            return new ExistingContent(true, blankChapterIds, downloadAssetIds);
        }

        public static ExistingContent of(Set<Long> blankChapterIds) {
            return of(blankChapterIds, Set.of());
        }
    }
}
