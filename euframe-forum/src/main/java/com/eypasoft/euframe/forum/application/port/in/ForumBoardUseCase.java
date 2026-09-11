package com.eypasoft.euframe.forum.application.port.in;

import java.time.Instant;
import java.util.List;

public interface ForumBoardUseCase {
    List<BoardView> listBoards(Long viewerId);
    BoardView getBoard(String slug, Long viewerId);
    FollowStatus toggleFollow(String slug, long userId);

    record BoardView(
            String id,
            String slug,
            String name,
            String description,
            String icon,
            /** 版块分类（老站 plate_cat）；未分类时为空串 */
            String categorySlug,
            String categoryName,
            /** 阅读权限 PUBLIC/SIGNIN/VIP */
            String viewAccess,
            /** 发帖门槛 ALL/SIGNIN/VIP/MODERATOR */
            String postAccess,
            long topicCount,
            long replyCount,
            long followCount,
            boolean followed,
            Instant lastActiveAt
    ) { }

    record FollowStatus(boolean followed, long count) { }
}
