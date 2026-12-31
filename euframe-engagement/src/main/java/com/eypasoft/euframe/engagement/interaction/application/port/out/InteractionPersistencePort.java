package com.eypasoft.euframe.engagement.interaction.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface InteractionPersistencePort {
    boolean isArticleLiked(long articleId, long actorId);
    /** 这些作品里被该用户点过赞的那几篇（走 (article_id, user_id, reaction_type) 唯一索引）。 */
    java.util.Set<Long> findLikedArticleIds(long actorId, java.util.Collection<Long> articleIds);
    boolean addArticleLike(long articleId, long actorId);
    boolean removeArticleLike(long articleId, long actorId);
    /** hot=true 按 (like_count, id) 倒序 keyset 翻页；否则按 id 倒序。游标为上一页末条根评论 id。 */
    CommentSlice findComments(long articleId, long actorId, Long cursor, int size, boolean hot);
    default CommentSlice findComments(
            long articleId, long actorId, Long cursor, int size, boolean hot, Set<Long> excludedAuthorIds
    ) {
        return findComments(articleId, actorId, cursor, size, hot);
    }
    CommentSlice findChildren(long articleId, long rootId, long actorId, Long cursor, int size);
    default CommentSlice findChildren(
            long articleId, long rootId, long actorId, Long cursor, int size, Set<Long> excludedAuthorIds
    ) {
        return findChildren(articleId, rootId, actorId, cursor, size);
    }
    Optional<CommentRecord> findThreadContaining(long articleId, long commentId, long actorId);
    default Optional<CommentRecord> findThreadContaining(
            long articleId, long commentId, long actorId, Set<Long> excludedAuthorIds
    ) {
        return findThreadContaining(articleId, commentId, actorId);
    }
    Optional<CommentTarget> findVisibleComment(long articleId, long commentId);
    boolean isUserInThread(long articleId, long rootCommentId, long userId);
    default CommentRecord createComment(long articleId, long actorId, Long rootCommentId, Long replyToUserId,
                                        String contentText, String contentHtml, List<Long> mentionUserIds) {
        return createComment(articleId, actorId, rootCommentId, replyToUserId,
                contentText, contentHtml, mentionUserIds, false);
    }

    CommentRecord createComment(long articleId, long actorId, Long rootCommentId, Long replyToUserId,
                                String contentText, String contentHtml, List<Long> mentionUserIds,
                                boolean pending);

    default CommentRecord createComment(long articleId, long actorId, Long rootCommentId, Long replyToUserId,
                                        String contentText, String contentHtml, List<Long> mentionUserIds,
                                        boolean pending, String guestReplyToName) {
        return createComment(articleId, actorId, rootCommentId, replyToUserId,
                contentText, contentHtml, mentionUserIds, pending);
    }
    boolean addCommentLike(long articleId, long commentId, long actorId);
    boolean removeCommentLike(long articleId, long commentId, long actorId);
    UserCommentSlice findUserComments(long userId, int offset, int size, CommentViewerPolicy.Audience audience);
    /** 评论与提及通知所需的作品展示快照；作品不存在或已软删时返回 empty。 */
    Optional<ArticleSummary> findArticleSummary(long articleId);

    /**
     * 作者本人软删除自己的作品评论（若为根评论则级联软删除其下子回复），并返回实际减少的公开可见评论数。
     */
    default int deleteOwnComment(long articleId, long commentId, long actorId) {
        throw new UnsupportedOperationException("deleteOwnComment is not implemented");
    }

    /** 读取单条评论的状态与归属信息（不过滤 status），供编辑与置顶前置校验。 */
    default Optional<CommentState> findCommentState(long articleId, long commentId) {
        throw new UnsupportedOperationException("findCommentState is not implemented");
    }

    /** 作者本人编辑评论正文并记录 edited_at，保留原有点赞与子回复。 */
    default Optional<CommentRecord> updateOwnComment(
            long articleId, long commentId, long actorId, String contentText, String contentHtml
    ) {
        throw new UnsupportedOperationException("updateOwnComment is not implemented");
    }

    /** 作品作者同事务原子替换置顶根评论：先取消同作品原有置顶，再置顶目标根评论。 */
    default Optional<CommentRecord> pinComment(long articleId, long commentId, long actorId) {
        throw new UnsupportedOperationException("pinComment is not implemented");
    }

    /** 作品作者取消指定评论的置顶状态（幂等）。 */
    default Optional<CommentRecord> unpinComment(long articleId, long commentId, long actorId) {
        throw new UnsupportedOperationException("unpinComment is not implemented");
    }

    record CommentState(
            long id,
            long userId,
            Long parentId,
            String status,
            boolean authorInGoodStanding,
            String guestAuthorName
    ) { }

    /** authorInGoodStanding：评论者未被封禁（AccountStandingSql 判定）；guestAuthorName：历史访客评论保留的游客昵称。 */
    record CommentTarget(
            long id, long userId, Long parentId, boolean authorInGoodStanding, String guestAuthorName, String content
    ) {
        public CommentTarget(long id, long userId, Long parentId, boolean authorInGoodStanding) {
            this(id, userId, parentId, authorInGoodStanding, null, "");
        }

        public CommentTarget(long id, long userId, Long parentId, boolean authorInGoodStanding, String guestAuthorName) {
            this(id, userId, parentId, authorInGoodStanding, guestAuthorName, "");
        }
    }
    record ArticleSummary(long id, long authorId, String title, String articleType) {
        public ArticleSummary(long id, String title, String articleType) {
            this(id, 0L, title, articleType);
        }
    }
    record CommentSlice(List<CommentRecord> roots, Long nextCursor, boolean hasMore) {
        public CommentSlice { roots = List.copyOf(roots); }
    }
    /**
     * @param authorInGoodStanding 评论者没被封禁（AccountStandingSql 判定）；封禁账号的评论楼层照留，内容换成屏蔽提示
     * @param guestAuthorName      老站游客写的评论：他当时填的昵称（账号是系统占位账号「历史访客」）；其余为 null
     * @param guestReplyToName     回复的是老站游客：那位游客的昵称（被回复者的账号同样是那个占位账号）；其余为 null
     */
    record CommentRecord(
            long id, long userId, Long replyToUserId, String content, String contentHtml, Instant createdAt,
            long likeCount, boolean liked, List<Long> mentionUserIds, List<CommentRecord> children,
            boolean authorInGoodStanding, String guestAuthorName, String guestReplyToName, long childCount,
            boolean pinned, Instant editedAt
    ) {
        public CommentRecord {
            children = List.copyOf(children);
            mentionUserIds = List.copyOf(mentionUserIds);
        }

        public CommentRecord(long id, long userId, Long replyToUserId, String content, String contentHtml, Instant createdAt,
                             long likeCount, boolean liked, List<Long> mentionUserIds, List<CommentRecord> children,
                             boolean authorInGoodStanding, String guestAuthorName, String guestReplyToName, long childCount) {
            this(id, userId, replyToUserId, content, contentHtml, createdAt, likeCount, liked, mentionUserIds,
                    children, authorInGoodStanding, guestAuthorName, guestReplyToName, childCount, false, null);
        }

        public CommentRecord(long id, long userId, Long replyToUserId, String content, String contentHtml, Instant createdAt,
                             long likeCount, boolean liked, List<Long> mentionUserIds, List<CommentRecord> children,
                             boolean authorInGoodStanding, String guestAuthorName, String guestReplyToName) {
            this(id, userId, replyToUserId, content, contentHtml, createdAt, likeCount, liked, mentionUserIds,
                    children, authorInGoodStanding, guestAuthorName, guestReplyToName, children.size(), false, null);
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
            String articleType,
            long likeCount,
            Long replyToUserId,
            String guestReplyToName,
            String replyExcerpt
    ) {
        public UserCommentRecord(
                long id,
                String content,
                Instant createdAt,
                long articleId,
                String articleTitle,
                String articleType
        ) {
            this(id, content, createdAt, articleId, articleTitle, articleType, 0L, null, null, null);
        }
    }
}
