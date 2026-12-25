package com.eypasoft.euframe.forum.application.port.in;


import java.time.Instant;
import java.util.List;

/**
 * 版主在前台行使的治理动作。
 *
 * 与管理端的 {@code ManageForumUseCase} 分开，而不是给它加 siteWide 参数：
 *   - 管理端接口挂在 /api/v1/admin/** 且被 SecurityConfig 限成 EDITOR，版主根本走不进去；
 *   - 版主的动作范围更窄（只限自己管的版块，且没有全站置顶/建版块/任命版主），
 *     分成两个入口后，"版主能做什么"由这个接口的方法列表直接说明，不用去读判权分支。
 *
 * 每个方法都会先按帖子/回复所属版块判权，无权抛 403。
 */
public interface ModerateBoardUseCase {

    /** 我管理的版块（前端据此决定要不要显示治理入口）。管理员返回 siteWide=true。 */
    ModeratorScope myScope(long actorId, boolean siteWide);

    /**
     * 我管的版块里待审的帖子（先到先审）。
     * 没有这个入口的话，非 EDITOR 的版主根本看不到本版待审帖——列表流只查 PUBLISHED。
     */
    ForumTopicUseCase.TopicPage pendingQueue(long actorId, boolean siteWide, String cursor, int size);

    /** 申请成为某版块的版主；已有待处理申请时返回 false（幂等，不报错）。 */
    boolean applyForModerator(String boardSlug, long userId, String reason);

    /** 版块的版主名单（公开信息，版块页展示"版主：xxx"）。 */
    List<ModeratorMember> listBoardModerators(String boardSlug);

    void reviewTopic(long topicId, boolean approve, String reason, long actorId, boolean siteWide);
    /** 版内置顶 / 取消置顶。全站置顶不在版主权限内。 */
    void pinTopicInBoard(long topicId, boolean pinned, long actorId, boolean siteWide);
    void featureTopic(long topicId, boolean featured, long actorId, boolean siteWide);
    void lockTopic(long topicId, boolean locked, long actorId, boolean siteWide);
    void takeDownTopic(long topicId, String reason, long actorId, boolean siteWide);
    void restoreTopic(long topicId, long actorId, boolean siteWide);
    void deleteTopic(long topicId, String reason, long actorId, boolean siteWide);
    void deleteReply(long replyId, String reason, long actorId, boolean siteWide);

    /** 精彩回复标记（老站的"设为精彩"）。 */
    void highlightReply(long replyId, boolean highlighted, long actorId, boolean siteWide);

    /** 把帖子移动到另一个版块；两个版块都要有权限（管理员除外）。 */
    void moveTopic(long topicId, String targetBoardSlug, long actorId, boolean siteWide);

    /** 代替楼主采纳答案（老站 question_answer_adopt_other）。 */
    void acceptAnswer(long topicId, long replyId, long actorId, boolean siteWide);

    /**
     * @param siteWide  是否全站管理员（不受版块限制）
     * @param boardSlugs 版主管理的版块 slug；siteWide 为 true 时无意义
     */
    record ModeratorScope(boolean siteWide, List<String> boardSlugs) {
        public ModeratorScope { boardSlugs = List.copyOf(boardSlugs); }
        public boolean any() { return siteWide || !boardSlugs.isEmpty(); }
    }

    record ModeratorMember(String userId, String displayName, String avatarUrl, Instant grantedAt) { }
}
