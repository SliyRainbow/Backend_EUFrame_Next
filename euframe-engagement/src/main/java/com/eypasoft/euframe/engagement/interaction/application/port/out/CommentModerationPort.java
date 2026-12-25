package com.eypasoft.euframe.engagement.interaction.application.port.out;

import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;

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
     * 将一条待审核评论原子更新为可见并递增所属作品的公开评论计数。
     */
    ApprovedComment approvePending(long commentId);

    /**
     * 删除这条评论，是根评论就连同它下面的回复；已删除的行不动。作品的评论数减去其中原本可见的条数。
     *
     * @return 这次删掉了几条、其中几条原本对读者可见
     */
    DeletedThread deleteThread(long commentId, long moderatorId, String reason);

    /**
     * 二级回复关联的根楼层与被回复对象原始数据。
     */
    record ReplyTarget(
            Long replyToUserId,
            String guestReplyToName,
            Long parentUserId,
            String parentGuestAuthorName,
            String parentExcerpt,
            ModerateCommentsUseCase.Status parentStatus
    ) { }

    /**
     * @param guestAuthorName 老站游客评论当时的署名；有它说明作者是「历史访客」占位账号
     * @param replyTarget     二级回复的父楼层与回复目标信息；根评论为 {@code null}
     * @param replyCount      根评论下仍可见的回复数
     */
    record CommentRow(
            long id, long articleId, String articleTitle, String articleType, long userId, String guestAuthorName,
            Long parentId, ReplyTarget replyTarget, int replyCount, String content,
            ModerateCommentsUseCase.Status status, long likeCount,
            Instant createdAt, Long deletedBy, Instant deletedAt, String deleteReason
    ) {
        public CommentRow(
                long id, long articleId, String articleTitle, String articleType, long userId, String guestAuthorName,
                Long parentId, int replyCount, String content, ModerateCommentsUseCase.Status status, long likeCount,
                Instant createdAt, Long deletedBy, Instant deletedAt, String deleteReason
        ) {
            this(id, articleId, articleTitle, articleType, userId, guestAuthorName,
                    parentId, null, replyCount, content, status, likeCount,
                    createdAt, deletedBy, deletedAt, deleteReason);
        }
    }

    record ApprovedComment(
            long id,
            long articleId,
            long articleAuthorId,
            String articleTitle,
            String articleType,
            long userId,
            Long parentUserId,
            Long replyToUserId,
            boolean replyTargetIsLegacyGuest,
            String content,
            List<Long> mentionUserIds
    ) {
        public ApprovedComment {
            mentionUserIds = mentionUserIds == null ? List.of() : List.copyOf(mentionUserIds);
        }

        public ApprovedComment(
                long id,
                long articleId,
                String articleTitle,
                String articleType,
                long userId,
                String content,
                List<Long> mentionUserIds
        ) {
            this(id, articleId, 0L, articleTitle, articleType, userId, null, null, false, content, mentionUserIds);
        }
    }

    record DeletedThread(int deleted, int visible) { }
}
