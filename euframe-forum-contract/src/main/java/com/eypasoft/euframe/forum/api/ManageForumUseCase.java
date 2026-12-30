package com.eypasoft.euframe.forum.api;

import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;

import com.eypasoft.euframe.common.model.PageResult;

import java.util.List;

/**
 * 论坛管理端用例（euframe-admin 消费）。
 * 所有处置动作与状态变更同事务写入 forum.moderation_event 审计。
 */
public interface ManageForumUseCase {

    // ---------- 版块 ----------
    /** 全部版块（含 HIDDEN），按 sort 升序。 */
    List<ForumAdministrationView.Board> listBoards();
    long createBoard(BoardUpsert command, long operatorId);
    void updateBoard(long boardId, BoardUpsert command, long operatorId);

    /** 版块分类（老站 plate_cat）。 */
    List<ForumAdministrationView.BoardCategory> listBoardCategories();
    long createBoardCategory(String slug, String name, int sort, long operatorId);
    void updateBoardCategory(long id, String name, int sort, long operatorId);
    /** 删除分类；其下版块变成"未分类"，不会被连带删除。 */
    void deleteBoardCategory(long id, long operatorId);

    // ---------- 帖子 ----------
    /** status/boardId/keyword 均可空；status 为空时不含 DELETED（回收站单独按 DELETED 查）。 */
    PageResult<ForumAdministrationView.TopicItem> listTopics(String status, Long boardId, String keyword, int page, int size);
    /** 按状态统计管理端帖子数量；status 为空时不含 DELETED。 */
    long countTopics(String status);
    /** 按记录编号倒序读取本帖的处置历史，包含回收站中的帖子。 */
    PageResult<ForumAdministrationView.TopicEvent> listTopicHistory(long topicId, int page, int size);
    /** 审核 PENDING 帖：通过发布 / 驳回（驳回原因回传作者通知）。 */
    void reviewTopic(long topicId, ReviewDecision decision, String reason, long operatorId);
    /** 置顶/精华/锁定；字段为 null 表示不变更。 */
    void moderateTopic(long topicId, TopicModeration command, long operatorId);
    /** 下架退回已发布帖（PUBLISHED → REJECTED），必填原因并通知作者修改后重新送审。 */
    void takeDownTopic(long topicId, String reason, long operatorId);
    /** 校验帖子存在且允许后台修订，供修订相关的只读查询复用。 */
    void requireRevisableTopic(long topicId);
    /** 管理端原地修订帖子标题、富文本正文、封面、阅读门槛与话题标签，同事务写入 REVISE 审计记录。 */
    void reviseTopic(long topicId, TopicRevision command, long operatorId);
    /** REJECTED/DELETED → PUBLISHED（回收站恢复或治理方撤销下架）。 */
    void restoreTopic(long topicId, long operatorId);
    /** 软删进回收站。 */
    void deleteTopic(long topicId, String reason, long operatorId);

    // ---------- 回复 ----------
    /**
     * 管理端跨帖巡检回帖列表（按创建时间倒序）。
     *
     * @param status   PUBLISHED（公开中，默认）或 DELETED（已删除审计记录）
     * @param topicId  可选指定帖子筛选
     * @param authorId 可选指定回复作者筛选
     * @param keyword  可选关键词（匹配回帖内容或所属帖子标题）
     */
    PageResult<ForumAdministrationView.ReplyItem> listReplies(
            String status, Long topicId, Long authorId, String keyword, int page, int size);

    /** 设置或取消精彩回复标记，首次标为精彩时通知回帖作者。 */
    void highlightReply(long replyId, boolean highlighted, long operatorId);

    /** 软删（含其楼中楼），同步帖子与版块回复计数。 */
    void deleteReply(long replyId, String reason, long operatorId);

    // 举报已迁至跨域举报中心（euframe-moderation / ManageReportsUseCase），论坛不再自持举报队列。

    enum ReviewDecision { APPROVE, REJECT }

    /** slug 创建后不可修改（前端路由与迁移数据依赖），更新时忽略。 */
    record BoardUpsert(String slug, String name, String description, String icon, int sort, String status,
                       Long categoryId, String viewAccess, String postAccess) { }

    record TopicModeration(String pinnedScope, Boolean featured, Boolean locked) { }

    record TopicRevision(String title, String content, String coverImage, String viewAccess,
                         String topicName, List<String> tagNames, String note) { }
}
