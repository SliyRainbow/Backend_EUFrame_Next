package com.eypasoft.euframe.user.api;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 用户拉黑关系的只读边界，供跨模块（关注、评论、论坛、通知等）执行拉黑拦截与内容隐藏。
 *
 * <p>站点工作人员（{@code ADMIN} / {@code EDITOR}）因审核与客服联络职责不受拉黑拦截与隐藏限制。</p>
 */
public interface UserBlockDirectory {

    UserBlockDirectory NONE = new UserBlockDirectory() {
        @Override
        public boolean isBlocked(long blockerId, long actorId) {
            return false;
        }

        @Override
        public Set<Long> blockerIdsOf(Collection<Long> candidateBlockerIds, long actorId) {
            return Set.of();
        }

        @Override
        public boolean isBlockedBetween(long actorId, long targetId) {
            return false;
        }

        @Override
        public Set<Long> blockedUserIdsForViewer(Long viewerId) {
            return Set.of();
        }
    };

    /**
     * 判断 {@code blockerId} 是否已拉黑 {@code actorId}（若 {@code actorId} 为站点工作人员则豁免，返回 {@code false}）。
     */
    boolean isBlocked(long blockerId, long actorId);

    /**
     * 批量返回 {@code candidateBlockerIds} 中已拉黑 {@code actorId} 的账号 id 集合
     * （若 {@code actorId} 为站点工作人员则豁免，返回空集合）。
     */
    default Set<Long> blockerIdsOf(Collection<Long> candidateBlockerIds, long actorId) {
        if (candidateBlockerIds == null || candidateBlockerIds.isEmpty() || actorId <= 0) {
            return Set.of();
        }
        Set<Long> blockers = new LinkedHashSet<>();
        for (Long blockerId : candidateBlockerIds) {
            if (blockerId != null && blockerId > 0 && isBlocked(blockerId, actorId)) {
                blockers.add(blockerId);
            }
        }
        return Set.copyOf(blockers);
    }

    /**
     * 判断 {@code actorId} 与 {@code targetId} 之间是否存在任一方向的拉黑关系
     * （若 {@code actorId} 为站点工作人员则豁免，返回 {@code false}）。
     */
    boolean isBlockedBetween(long actorId, long targetId);

    /**
     * 返回 {@code viewerId} 拉黑的账号 id 集合，用于列表查询时隐藏被拉黑用户的评论/回复。
     * 匿名查看者或站点工作人员（{@code ADMIN} / {@code EDITOR}）返回空集合。
     */
    Set<Long> blockedUserIdsForViewer(Long viewerId);
}
