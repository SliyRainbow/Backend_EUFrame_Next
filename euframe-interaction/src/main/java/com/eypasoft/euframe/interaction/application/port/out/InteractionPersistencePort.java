package com.eypasoft.euframe.interaction.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InteractionPersistencePort {
    boolean isArticleLiked(long articleId, long actorId);
    boolean addArticleLike(long articleId, long actorId);
    boolean removeArticleLike(long articleId, long actorId);
    /** hot=true 按 (like_count, id) 倒序 keyset 翻页；否则按 id 倒序。游标为上一页末条根评论 id。 */
    CommentSlice findComments(long articleId, long actorId, Long cursor, int size, boolean hot);
    Optional<CommentTarget> findVisibleComment(long articleId, long commentId);
    boolean isUserInThread(long articleId, long rootCommentId, long userId);
    CommentRecord createComment(long articleId, long actorId, Long rootCommentId, Long replyToUserId,
                                String contentText, String contentHtml, List<Long> mentionUserIds);
    boolean addCommentLike(long articleId, long commentId, long actorId);
    boolean removeCommentLike(long articleId, long commentId, long actorId);
    UserCommentSlice findUserComments(long userId, int offset, int size);
    /** 提及通知的展示快照；文章不存在时返回 empty。 */
    Optional<ArticleSummary> findArticleSummary(long articleId);

    record CommentTarget(long id, long userId, Long parentId) { }
    record ArticleSummary(long id, String title, String articleType) { }
    record CommentSlice(List<CommentRecord> roots, Long nextCursor, boolean hasMore) {
        public CommentSlice { roots = List.copyOf(roots); }
    }
    record CommentRecord(
            long id, long userId, Long replyToUserId, String content, String contentHtml, Instant createdAt,
            long likeCount, boolean liked, List<Long> mentionUserIds, List<CommentRecord> children
    ) {
        public CommentRecord {
            children = List.copyOf(children);
            mentionUserIds = List.copyOf(mentionUserIds);
        }
    }
    record UserCommentSlice(List<UserCommentRecord> items, long total) {
        public UserCommentSlice { items = List.copyOf(items); }
    }
    record UserCommentRecord(
            long id,
            String content,
            Instant createdAt,
            long articleId,
            String articleTitle,
            String articleType
    ) { }
}
