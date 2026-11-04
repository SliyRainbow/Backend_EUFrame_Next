package com.eypasoft.euframe.interaction.application.port.out;

import com.eypasoft.euframe.interaction.application.port.in.ModerateCommentsUseCase;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 后台评论管理的读写，与读者端的评论查询分开：这里看得到已删除的评论，删除语句同事务维护作品的评论数。
 * 只列未删除作品下的评论。
 */
public interface CommentModerationPort {

    List<CommentRow> find(ModerateCommentsUseCase.Query query, long offset, int limit);

    long count(ModerateCommentsUseCase.Query query);

    Optional<CommentRow> findById(long commentId);

    /**
     * 删除这条评论，是根评论就连同它下面的回复；已删除的行不动。作品的评论数减去其中原本可见的条数。
     *
     * @return 这次删掉了几条、其中几条原本对读者可见
     */
    DeletedThread deleteThread(long commentId, long moderatorId, String reason);

    /**
     * @param guestAuthorName 老站游客评论当时的署名；有它说明作者是「历史访客」占位账号
     * @param replyCount      根评论下仍可见的回复数
     */
    record CommentRow(
            long id, long articleId, String articleTitle, String articleType, long userId, String guestAuthorName,
            Long parentId, int replyCount, String content, ModerateCommentsUseCase.Status status, long likeCount,
            Instant createdAt, Long deletedBy, Instant deletedAt, String deleteReason
    ) { }

    record DeletedThread(int deleted, int visible) { }
}
