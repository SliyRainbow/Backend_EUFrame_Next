package com.eypasoft.euframe.engagement.interaction.application.port.in;

import java.time.Instant;
import java.util.List;

public interface ArticleInteractionUseCase {
    ArticleStatus getArticleStatus(long articleId, Long actorId);
    boolean addArticleLike(long articleId, long actorId);
    boolean removeArticleLike(long articleId, long actorId);
    CommentPage getComments(long articleId, Long actorId, Long cursor, int size, CommentSort sort);
    CommentPage getChildren(long articleId, long rootId, Long actorId, Long cursor, int size);
    CommentView getThreadContaining(long articleId, long commentId, Long actorId);
    CommentView createComment(long articleId, long actorId, CreateComment command);
    default int deleteOwnComment(long articleId, long commentId, long actorId) {
        throw new UnsupportedOperationException("deleteOwnComment is not implemented");
    }
    default CommentView editOwnComment(long articleId, long commentId, long actorId, String content) {
        throw new UnsupportedOperationException("editOwnComment is not implemented");
    }
    default CommentView pinComment(long articleId, long commentId, long actorId) {
        throw new UnsupportedOperationException("pinComment is not implemented");
    }
    default CommentView unpinComment(long articleId, long commentId, long actorId) {
        throw new UnsupportedOperationException("unpinComment is not implemented");
    }
    boolean addCommentLike(long articleId, long commentId, long actorId);
    boolean removeCommentLike(long articleId, long commentId, long actorId);
    UserCommentPage getUserComments(long userId, Long viewerId, int page, int size);

    enum CommentSort { LATEST, HOT }

    record ArticleStatus(boolean liked) { }

    record CreateComment(
            String content,
            Long parentId,
            Long replyToUserId,
            List<Long> mentionUserIds,
            boolean bypassReview
    ) {
        public CreateComment {
            mentionUserIds = mentionUserIds == null ? List.of() : List.copyOf(mentionUserIds);
        }

        public CreateComment(String content, Long parentId, Long replyToUserId, List<Long> mentionUserIds) {
            this(content, parentId, replyToUserId, mentionUserIds, false);
        }
    }

    record CommentMention(String userId, String displayName) { }

    record CommentPage(List<CommentView> items, String nextCursor, boolean hasMore) {
        public CommentPage { items = List.copyOf(items); }
    }

    record CommentView(
            String id,
            String userId,
            String author,
            String avatarUrl,
            String content,
            String contentHtml,
            Instant createdAt,
            long likes,
            boolean liked,
            String replyToUserId,
            String replyToUser,
            List<CommentMention> mentions,
            List<CommentView> children,
            boolean authorBanned,
            boolean authorGuest,
            boolean replyToGuest,
            boolean pending,
            long childCount,
            Integer authorLevel,
            boolean pinned,
            Instant editedAt
    ) {
        public CommentView {
            children = List.copyOf(children);
            mentions = List.copyOf(mentions);
        }

        public CommentView(String id, String userId, String author, String avatarUrl, String content, String contentHtml,
                           Instant createdAt, long likes, boolean liked, String replyToUserId, String replyToUser,
                           List<CommentMention> mentions, List<CommentView> children, boolean authorBanned,
                           boolean authorGuest, boolean replyToGuest, boolean pending, long childCount,
                           Integer authorLevel) {
            this(id, userId, author, avatarUrl, content, contentHtml, createdAt, likes, liked, replyToUserId,
                    replyToUser, mentions, children, authorBanned, authorGuest, replyToGuest, pending, childCount,
                    authorLevel, false, null);
        }

        public CommentView(String id, String userId, String author, String avatarUrl, String content, String contentHtml,
                           Instant createdAt, long likes, boolean liked, String replyToUserId, String replyToUser,
                           List<CommentMention> mentions, List<CommentView> children, boolean authorBanned,
                           boolean authorGuest, boolean replyToGuest, boolean pending, long childCount) {
            this(id, userId, author, avatarUrl, content, contentHtml, createdAt, likes, liked, replyToUserId,
                    replyToUser, mentions, children, authorBanned, authorGuest, replyToGuest, pending, childCount, null);
        }

        public CommentView(String id, String userId, String author, String avatarUrl, String content, String contentHtml,
                           Instant createdAt, long likes, boolean liked, String replyToUserId, String replyToUser,
                           List<CommentMention> mentions, List<CommentView> children, boolean authorBanned,
                           boolean authorGuest, boolean replyToGuest, boolean pending) {
            this(id, userId, author, avatarUrl, content, contentHtml, createdAt, likes, liked, replyToUserId, replyToUser,
                    mentions, children, authorBanned, authorGuest, replyToGuest, pending, children.size());
        }

        public CommentView(
                String id,
                String userId,
                String author,
                String avatarUrl,
                String content,
                String contentHtml,
                Instant createdAt,
                long likes,
                boolean liked,
                String replyToUserId,
                String replyToUser,
                List<CommentMention> mentions,
                List<CommentView> children,
                boolean authorBanned,
                boolean authorGuest,
                boolean replyToGuest
        ) {
            this(id, userId, author, avatarUrl, content, contentHtml, createdAt, likes, liked,
                    replyToUserId, replyToUser, mentions, children, authorBanned, authorGuest, replyToGuest, false);
        }
    }

    record UserCommentPage(
            List<UserCommentView> content,
            long totalElements,
            int totalPages,
            int number,
            int size,
            boolean first,
            boolean last,
            boolean empty,
            int numberOfElements
    ) {
        public UserCommentPage { content = List.copyOf(content); }
    }

    record UserCommentView(
            long id,
            String content,
            Instant createTime,
            long articleId,
            String articleTitle,
            String articleType,
            String articleCover,
            String articleSummary,
            String articleAuthorName,
            long likeCount,
            String replyToUser,
            String replyExcerpt
    ) {
        public UserCommentView(
                long id,
                String content,
                Instant createTime,
                long articleId,
                String articleTitle,
                String articleType,
                String articleCover
        ) {
            this(id, content, createTime, articleId, articleTitle, articleType, articleCover, null, null, 0L, null, null);
        }
    }
}
