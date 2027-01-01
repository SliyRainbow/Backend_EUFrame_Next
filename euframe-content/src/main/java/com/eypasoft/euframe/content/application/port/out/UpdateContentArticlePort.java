package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface UpdateContentArticlePort {

    Optional<ArticleEditState> findState(long articleId);

    /**
     * 批量读取作品基础状态（作者、状态、版本），用于批量删除与批量状态变更，跳过编辑态关联子查询。
     */
    Map<Long, BatchArticleState> findBatchStates(Collection<Long> articleIds);

    /**
     * 把写模型落到作品本身（作品行与全部组成），作品版本加一。
     *
     * @param authorId 作品作者：作者自己编辑时是当前用户，修订稿审核通过时是修订稿的作者
     */
    long update(long articleId, long authorId, long expectedVersion, ContentArticleWriteModel model);

    /**
     * 作者删除自己的作品（软删除）：读者、列表、搜索、媒体门禁从此都看不到它。
     *
     * @return 作品不在、不归这位作者或版本已变时为 false
     */
    boolean softDelete(long articleId, long authorId, long expectedVersion);

    /**
     * 集合化批量软删除，按每条预期版本号执行乐观锁校验，返回实际成功软删除的作品 ID 集合。
     */
    Set<Long> batchSoftDelete(long authorId, Collection<VersionedArticle> targets);

    /**
     * 作者变更自己作品的状态（例如归档或转为草稿），使用乐观锁保护。
     *
     * @return 作品不在、不归这位作者或版本已变时为 false
     */
    boolean updateStatus(long articleId, long authorId, long expectedVersion, ArticleStatus status);

    /**
     * 集合化批量状态变更，按每条预期版本号执行乐观锁校验，返回实际成功更新的作品 ID 集合。
     */
    Set<Long> batchUpdateStatus(long authorId, ArticleStatus status, Collection<VersionedArticle> targets);

    record BatchArticleState(
            long articleId,
            long authorId,
            ArticleStatus status,
            long version
    ) { }

    record VersionedArticle(
            long articleId,
            long expectedVersion
    ) { }

    /**
     * @param blankChapterIds 小说里正文为空（没有文字也没有本站插图）的章节；其它品类恒为空
     * @param hasRevision     作品有没有修订稿
     */
    record ArticleEditState(
            long articleId,
            long authorId,
            ArticleType type,
            ArticleStatus status,
            Instant publishedAt,
            long version,
            Set<Long> blankChapterIds,
            boolean hasRevision,
            Set<Long> downloadAssetIds
    ) {
        public ArticleEditState(long articleId, long authorId, ArticleType type, ArticleStatus status, Instant publishedAt,
                                long version, Set<Long> blankChapterIds, boolean hasRevision) {
            this(articleId, authorId, type, status, publishedAt, version, blankChapterIds, hasRevision, Set.of());
        }
        public ArticleEditState {
            downloadAssetIds = Set.copyOf(downloadAssetIds);
            blankChapterIds = Set.copyOf(blankChapterIds);
        }
    }
}
