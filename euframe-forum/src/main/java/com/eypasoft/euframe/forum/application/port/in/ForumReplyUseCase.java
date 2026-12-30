package com.eypasoft.euframe.forum.application.port.in;

import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.AuthorView;

import java.time.Instant;
import java.util.List;

public interface ForumReplyUseCase {
    /**
     * 主楼翻页，楼中楼随主楼一次带出。
     * OLDEST/NEWEST 按楼层（即 id）正/倒序；HOT 按点赞数倒序（同赞数新楼在前）。
     * authorOnly=true 只看楼主；viewerId 用于标记已点赞。
     */
    ReplyPage listReplies(long topicId, Long cursor, int size, ReplySort sort, boolean authorOnly, Long viewerId);
    ReplyView createReply(long topicId, long authorId, CreateReply command);

    /** 楼中楼分页：展开某个主楼下的更多回复。 */
    ChildPage listChildren(long topicId, long parentReplyId, Long cursor, int size, Long viewerId);
    ReactionStatus setReplyReaction(long topicId, long replyId, long userId, boolean active);
    /** 作者删除自己的回复（软删；主楼级联其楼中楼，同步帖子/版块计数）。已采纳回复不可删。 */
    void deleteOwnReply(long topicId, long replyId, long actorId);

    /** 作者编辑自己的回复正文并记录 editedAt。 */
    default ReplyView editOwnReply(long topicId, long replyId, long actorId, String content) {
        throw new UnsupportedOperationException("editOwnReply is not implemented");
    }

    enum ReplySort { OLDEST, NEWEST, HOT }

    record CreateReply(String content, Long parentReplyId, Long replyToUserId) { }

    record ReactionStatus(boolean active, long count) { }

    record ReplyView(
            String id,
            Integer floorNo,
            AuthorView author,
            String contentHtml,
            String replyToUserId,
            String replyToUserName,
            boolean accepted,
            long likeCount,
            boolean liked,
            /** 版主标记的精彩回复，帖子顶部会单独展示 */
            boolean highlighted,
            /** 楼中楼总数（children 可能只带了前几条） */
            long childCount,
            Instant createdAt,
            List<ReplyView> children,
            /** 作者账号已被封禁：楼层照留，版主和管理员看到原文与提示 */
            boolean authorBanned,
            /** 这位查看者看到的是屏蔽提示：contentHtml 为空串 */
            boolean contentMasked,
            Instant editedAt
    ) {
        public ReplyView { children = List.copyOf(children); }

        public ReplyView(
                String id,
                Integer floorNo,
                AuthorView author,
                String contentHtml,
                String replyToUserId,
                String replyToUserName,
                boolean accepted,
                long likeCount,
                boolean liked,
                boolean highlighted,
                long childCount,
                Instant createdAt,
                List<ReplyView> children,
                boolean authorBanned,
                boolean contentMasked
        ) {
            this(id, floorNo, author, contentHtml, replyToUserId, replyToUserName, accepted, likeCount, liked,
                    highlighted, childCount, createdAt, children, authorBanned, contentMasked, null);
        }
    }

    /** 某个主楼下楼中楼的翻页结果。 */
    record ChildPage(List<ReplyView> items, String nextCursor, boolean hasMore) {
        public ChildPage { items = List.copyOf(items); }
    }

    /**
     * @param highlighted 本帖的精彩回复（版主标记）。与 items 是同一批数据的另一个切面，
     *                    只在第一页返回——翻页时再重复一遍没有意义。
     */
    record ReplyPage(List<ReplyView> items, List<ReplyView> highlighted, String nextCursor, boolean hasMore) {
        public ReplyPage {
            items = List.copyOf(items);
            highlighted = List.copyOf(highlighted);
        }
    }
}
