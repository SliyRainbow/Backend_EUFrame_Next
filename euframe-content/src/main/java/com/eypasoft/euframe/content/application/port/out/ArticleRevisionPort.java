package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * 已发布作品的修订稿：作者对线上作品的待定改动，审核通过前读者看到的仍是线上版本。
 *
 * <p>修订稿的每次改动都推进作品的版本号，与作品本身的写入共用一个乐观锁——
 * 作者的编辑器、审核员的操作都按这一个版本号判断有没有人抢先改过。
 * 返回 {@link OptionalLong} 的写入在条件对不上（作品不在、不归这位作者、不在该状态、版本已变）时为空，由调用方报冲突。</p>
 */
public interface ArticleRevisionPort {

    Optional<StoredRevision> find(long articleId);

    /** 作者保存修订稿，已有就覆盖（同时清掉上次的驳回原因）；作品必须仍在发布 */
    OptionalLong save(long articleId, long authorId, long expectedVersion, CreateContentArticleCommand content,
                      ArticleRevisionStatus status);

    /** 作者放弃修订稿 */
    OptionalLong discard(long articleId, long authorId, long expectedVersion);

    /** 审核员在待审修订稿上原位修订内容：保持修订稿排队顺序与待审状态不变，同时推进作品版本号 */
    default OptionalLong updateInReview(long articleId, long expectedVersion, CreateContentArticleCommand content) {
        return OptionalLong.empty();
    }

    /** 审核员驳回待审的修订稿，线上版本不变 */
    OptionalLong reject(long articleId, String reason, long expectedVersion);

    /** 作品被下架退回：待审的修订稿撤出审核队列、回到草稿，留给作者接着改 */
    void withdrawFromReview(long articleId);

    /** 修订稿随作品本身的写入一起失效（并入了作品、作品被删除）：在调用方的事务里直接删掉 */
    void delete(long articleId);

    /** 批量删除已删除作品对应的修订稿 */
    default void deleteBatch(Collection<Long> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) return;
        for (long articleId : articleIds) {
            delete(articleId);
        }
    }

    /**
     * @param content     作者写入的完整作品（富文本已净化）；其中的状态字段不用，修订稿的状态看 {@code status}
     * @param submittedAt 进入审核队列的时间，没送审过时为 null
     */
    record StoredRevision(
            ArticleRevisionStatus status,
            CreateContentArticleCommand content,
            String rejectionReason,
            Instant submittedAt,
            Instant updatedAt
    ) { }
}
