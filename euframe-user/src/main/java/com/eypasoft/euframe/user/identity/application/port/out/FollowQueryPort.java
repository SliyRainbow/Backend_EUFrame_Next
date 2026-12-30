package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

/** Relationship queries used by profile disclosure and social lists. */
public interface FollowQueryPort {
    boolean isFollowing(Long followerId, Long followingId);
    long followerCount(Long userId);
    long followingCount(Long userId);
    /** Related account IDs in descending relationship ID order; true selects accounts followed by the owner. */
    PageResult<Long> accountIds(Long userId, boolean following, PageWindow page);

    /** Follower count, following count, and viewer follow flags for a profile in a single query. */
    ProfileFollowSummary profileSummary(Long targetUserId, Long viewerUserId);

    record ProfileFollowSummary(
            long followerCount,
            long followingCount,
            boolean viewerFollowsTarget,
            boolean targetFollowsViewer
    ) {
        public static final ProfileFollowSummary EMPTY = new ProfileFollowSummary(0L, 0L, false, false);

        public boolean isMutual() {
            return viewerFollowsTarget && targetFollowsViewer;
        }
    }
}
