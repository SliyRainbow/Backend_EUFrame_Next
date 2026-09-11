package com.eypasoft.euframe.forum.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;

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
    /** 审核 PENDING 帖：通过发布 / 驳回（驳回原因回传作者通知）。 */
    void reviewTopic(long topicId, ReviewDecision decision, String reason, long operatorId);
    /** 置顶/精华/锁定；字段为 null 表示不变更。 */
    void moderateTopic(long topicId, TopicModeration command, long operatorId);
    void hideTopic(long topicId, String reason, long operatorId);
    /** HIDDEN/DELETED → PUBLISHED。 */
    void restoreTopic(long topicId, long operatorId);
    /** 软删进回收站。 */
    void deleteTopic(long topicId, String reason, long operatorId);

    // ---------- 回复 ----------
    /** 软删（含其楼中楼），同步帖子与版块回复计数。 */
    void deleteReply(long replyId, String reason, long operatorId);

    // 举报已迁至跨域举报中心（euframe-moderation / ManageReportsUseCase），论坛不再自持举报队列。

    enum ReviewDecision { APPROVE, REJECT }

    /** slug 创建后不可修改（前端路由与迁移数据依赖），更新时忽略。 */
    record BoardUpsert(String slug, String name, String description, String icon, int sort, String status,
                       Long categoryId, String viewAccess, String postAccess) { }

    record TopicModeration(String pinnedScope, Boolean featured, Boolean locked) { }
}
