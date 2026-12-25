package com.eypasoft.euframe.engagement.interaction.application.port.out;

import java.util.Collection;
import java.util.Map;

/**
 * 评论关联作品的卡片快照投影（封面、摘要、作者昵称）；
 * interaction 模块不直接依赖 content 内部实现，由组合根桥接。
 */
public interface CommentArticleSnapshotPort {
    CommentArticleSnapshotPort NONE = (articleIds, viewerId) -> Map.of();

    Map<Long, ArticleSnapshot> findByIds(Collection<Long> articleIds, Long viewerId);

    record ArticleSnapshot(String coverUrl, String summary, String authorName) { }
}
