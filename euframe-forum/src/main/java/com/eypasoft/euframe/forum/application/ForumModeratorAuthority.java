package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 论坛管理动作的判权：全站管理员放行一切，版主只在自己管的版块内放行。
 *
 * 单独抽出来而不是散在 ForumModerationService 各方法里，是因为「谁能做什么」这件事
 * 需要一处说清、一处改到：新增管理动作时必须显式选一个 require* 方法，漏判权会很显眼。
 */
@Component
public class ForumModeratorAuthority {

    /** 版主够用的动作。全站置顶、建/改版块、任命版主不在其中，只有管理员能做。 */
    public enum Action { REVIEW, TAKE_DOWN, RESTORE, DELETE, PIN_BOARD, FEATURE, LOCK, DELETE_REPLY,
                         HIGHLIGHT_REPLY, MOVE_BOARD, EDIT_TOPIC, ACCEPT_ANSWER }

    private final ForumModeratorPersistencePort moderators;

    public ForumModeratorAuthority(ForumModeratorPersistencePort moderators) {
        this.moderators = moderators;
    }

    /**
     * 判断某人对某版块是否有管理权。
     *
     * @param siteWide 调用方（入站适配器）解析出的全站管理身份（EDITOR/ADMIN）
     */
    public boolean canModerateBoard(long boardId, long actorId, boolean siteWide) {
        return siteWide || moderators.isModerator(boardId, actorId);
    }

    /** 无权时抛 403。文案不透露"你不是这个版块的版主"以外的信息。 */
    public void requireBoardAuthority(long boardId, long actorId, boolean siteWide, Action action) {
        if (canModerateBoard(boardId, actorId, siteWide)) return;
        throw new BusinessException(403, "只有该版块的版主或管理员可以" + describe(action));
    }

    /** 仅限全站管理员的动作（全站置顶、版块增改、任命版主）。 */
    public void requireSiteWide(boolean siteWide, String action) {
        if (siteWide) return;
        throw new BusinessException(403, "只有管理员可以" + action);
    }

    /** 版主管理的版块；管理员返回空列表表示「不受版块限制」，由调用方按 siteWide 区分。 */
    public List<Long> moderatedBoards(long actorId) {
        return moderators.boardIdsOf(actorId);
    }

    private static String describe(Action action) {
        return switch (action) {
            case REVIEW -> "审核该帖";
            case TAKE_DOWN -> "下架退回该帖";
            case RESTORE -> "恢复该帖";
            case DELETE -> "删除该帖";
            case PIN_BOARD -> "置顶该帖";
            case FEATURE -> "设置精华";
            case LOCK -> "锁定该帖";
            case DELETE_REPLY -> "删除该回复";
            case HIGHLIGHT_REPLY -> "设置精彩回复";
            case MOVE_BOARD -> "移动该帖";
            case EDIT_TOPIC -> "编辑该帖";
            case ACCEPT_ANSWER -> "代为采纳答案";
        };
    }
}
