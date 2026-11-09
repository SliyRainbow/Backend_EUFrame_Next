package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import org.springframework.stereotype.Component;

/**
 * 修订稿审核通过：修订稿里的作品以作者的身份照常过一遍写入校验（资产归属按作者判，站点规则按此刻的），
 * 落到作品本身，再删掉修订稿。送审之后资产被隔离、子分类停用，都会在这里拦下——审核员看到原因，只能驳回。
 */
@Component
class ArticleRevisionApplier {

    private final UpdateContentArticlePort articles;
    private final ArticleRevisionPort revisions;
    private final ContentArticleWriteModelPreparer preparer;

    ArticleRevisionApplier(
            UpdateContentArticlePort articles, ArticleRevisionPort revisions, ContentArticleWriteModelPreparer preparer
    ) {
        this.articles = articles;
        this.revisions = revisions;
        this.preparer = preparer;
    }

    /** 调用方已在事务里；返回生效后的作品标题（通知作者时用新标题） */
    String apply(long articleId, long expectedVersion) {
        UpdateContentArticlePort.ArticleEditState state = articles.findState(articleId)
                .orElseThrow(() -> new BusinessException(404, "目标内容不存在或已删除"));
        if (state.version() != expectedVersion) {
            throw new BusinessException(409, "稿件已被修改或由其他审核员处理，请刷新后重试");
        }
        ArticleRevisionPort.StoredRevision revision = revisions.find(articleId)
                .filter(stored -> stored.status() == ArticleRevisionStatus.IN_REVIEW)
                .orElseThrow(() -> new BusinessException(409, "这部作品没有待审核的修订稿"));
        ContentArticleWriteModel model = preparer.prepareForWrite(
                revision.content(), state.authorId(), ArticleStatus.PUBLISHED, state.publishedAt(),
                ContentArticleWriteModelPreparer.ExistingContent.of(state.blankChapterIds(), state.downloadAssetIds())
        );
        articles.update(articleId, state.authorId(), expectedVersion, model);
        revisions.delete(articleId);
        return model.title();
    }
}
