package com.eypasoft.euframe.engagement.api;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;

/**
 * 后台评论管理：翻看全站的作品评论、删除违规评论。编辑即可操作，由 admin 组合。
 *
 * <p>删除是软删除：读者看不到，作品的评论数同事务递减；删根评论连同它下面的回复一起删；
 * 评论作者会收到附原因的站内通知。删除信息（谁、何时、为什么）留在评论上备查。</p>
 */
public interface ModerateCommentsUseCase {

    /** 最新的在前；关键词按评论文字模糊匹配 */
    PageResult<Item> list(Query query, PageWindow page);

    /** 按条件仅统计评论数量，不拉取行记录或关联作者。 */
    long count(Query query);

    /** 审核通过一条处于待审核（{@code PENDING}）状态的评论并递增所属作品评论数。 */
    Approval approve(long commentId, long moderatorId);

    /** @return 删掉的评论属于哪部作品、一共删了几条（含随根评论一起删的回复） */
    Deletion delete(long commentId, String reason, long moderatorId);

    /** 与评论表的状态一致；后台只按「可见」「已删除」筛选，另两种读者端没用过 */
    enum Status { VISIBLE, HIDDEN, PENDING, DELETED }

    /** 各条件都可以不给；status 不给时看可见的评论 */
    record Query(String keyword, Long articleId, Long userId, Status status) {
        public Query {
            if (status == null) status = Status.VISIBLE;
        }
    }

    /**
     * 二级回复所属根楼层与被回复对象的上下文摘要；根评论本身为 {@code null}。
     *
     * @param parentId          所属根楼层评论 ID
     * @param parentAuthorName  根楼层作者展示名（含历史访客署名）
     * @param parentExcerpt     根楼层评论纯文本摘要
     * @param parentDeleted     根楼层评论是否已处于删除态
     * @param replyToAuthorName 楼中楼内专门回复的非层主对象展示名；直接回复层主时为 {@code null}
     */
    record ReplyContext(
            @JsonSerialize(using = ToStringSerializer.class) long parentId,
            String parentAuthorName,
            String parentExcerpt,
            boolean parentDeleted,
            String replyToAuthorName
    ) { }

    /**
     * @param parentId     回复所属的根评论；根评论为 null
     * @param replyContext 二级回复的父楼层与回复对象摘要；根评论为 null
     * @param replyCount   根评论下仍可见的回复数（删根评论会一起删掉它们）
     * @param authorName   老站游客的评论显示当时的署名
     * @param legacyGuest  老站游客的评论：作者账号只是占位，没有可以查看或处置的真人账号
     */
    record Item(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            @JsonSerialize(using = ToStringSerializer.class) long articleId, String articleTitle, String articleType,
            @JsonSerialize(using = ToStringSerializer.class) long authorId, String authorName, String authorAvatarUrl,
            boolean legacyGuest,
            @JsonSerialize(using = ToStringSerializer.class) Long parentId, ReplyContext replyContext, int replyCount,
            String content, Status status, long likeCount, Instant createdAt,
            @JsonSerialize(using = ToStringSerializer.class) Long deletedBy, String deletedByName,
            Instant deletedAt, String deleteReason
    ) {
        public Item(
                long id, long articleId, String articleTitle, String articleType,
                long authorId, String authorName, String authorAvatarUrl, boolean legacyGuest,
                Long parentId, int replyCount, String content, Status status, long likeCount, Instant createdAt,
                Long deletedBy, String deletedByName, Instant deletedAt, String deleteReason
        ) {
            this(id, articleId, articleTitle, articleType, authorId, authorName, authorAvatarUrl, legacyGuest,
                    parentId, null, replyCount, content, status, likeCount, createdAt,
                    deletedBy, deletedByName, deletedAt, deleteReason);
        }
    }

    record Approval(
            @JsonSerialize(using = ToStringSerializer.class) long articleId,
            @JsonSerialize(using = ToStringSerializer.class) long commentId
    ) { }

    record Deletion(@JsonSerialize(using = ToStringSerializer.class) long articleId, int deletedCount) { }
}
