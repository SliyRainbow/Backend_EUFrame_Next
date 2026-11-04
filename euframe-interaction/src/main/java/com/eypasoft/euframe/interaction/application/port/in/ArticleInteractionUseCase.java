package com.eypasoft.euframe.interaction.application.port.in;

import java.time.Instant;
import java.util.List;

public interface ArticleInteractionUseCase {
    ArticleStatus getArticleStatus(long articleId, Long actorId);
    boolean addArticleLike(long articleId, long actorId);
    boolean removeArticleLike(long articleId, long actorId);
    /** LATEST 按 id 倒序；HOT 按 (like_count, id) 倒序。游标均为上一页末条根评论 id。 */
    CommentPage getComments(long articleId, Long actorId, Long cursor, int size, CommentSort sort);
    CommentView createComment(long articleId, long actorId, CreateComment command);
    boolean addCommentLike(long articleId, long commentId, long actorId);
    boolean removeCommentLike(long articleId, long commentId, long actorId);
    UserCommentPage getUserComments(long userId, int page, int size);

    enum CommentSort { LATEST, HOT }

    record ArticleStatus(boolean liked) { }
    /**
     * @param content        评论正文，富文本（与论坛回复同一形态：p/br、pre&gt;code、img、
     *                       span[data-mention]）。服务端净化后入库，并派生纯文本投影。
     * @param mentionUserIds 被 @ 的用户 id。这是发通知的权威名单，由客户端显式带上（服务端会校验）；
     *                       正文里的 span[data-mention] 只负责展示。
     */
    record CreateComment(String content, Long parentId, Long replyToUserId, List<Long> mentionUserIds) {
        public CreateComment {
            mentionUserIds = mentionUserIds == null ? List.of() : List.copyOf(mentionUserIds);
        }
    }
    /** 正文里 "@昵称" 对应的真实用户，前端据此把文本高亮成主页链接。 */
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
            /** 净化后的富文本；空串表示这是条纯文本老评论，按 content 渲染 */
            String contentHtml,
            Instant createdAt,
            long likes,
            boolean liked,
            String replyToUserId,
            String replyToUser,
            List<CommentMention> mentions,
            List<CommentView> children,
            /** 评论者账号已被封禁：楼层照留，content / contentHtml 为空串、mentions 为空，前端显示屏蔽提示 */
            boolean authorBanned,
            /** 老站游客写的：author 是他当时填的昵称，userId 是系统占位账号，没有个人主页可去 */
            boolean authorGuest,
            /** 回复的是老站游客：replyToUser 是那位游客的昵称，同样没有个人主页可去 */
            boolean replyToGuest
    ) {
        public CommentView {
            children = List.copyOf(children);
            mentions = List.copyOf(mentions);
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
            String articleCover
    ) { }
}
