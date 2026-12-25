package com.eypasoft.euframe.engagement.interaction.application.port.out;

import java.util.List;

/** 内容域提供公开评论列表的查看者过滤条件，持久化端口在分页前应用。 */
public interface CommentViewerPolicy {
    Audience audience(Long viewerId);

    record Audience(List<String> ratings, List<String> articleTypes) {
        public Audience {
            ratings = List.copyOf(ratings);
            articleTypes = List.copyOf(articleTypes);
        }
    }
}
