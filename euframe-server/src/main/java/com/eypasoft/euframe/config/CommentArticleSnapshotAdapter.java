package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentArticleSnapshotPort;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组合根桥接：为个人主页评论卡片批量补齐关联作品的封面、摘要与作者昵称。
 *
 * <p>严格通过 {@code euframe-content-contract} 与 {@code euframe-user-contract} 公开契约通信，
 * 不穿透访问 {@code euframe-content} 模块内部访问策略类。</p>
 */
@Component
public class CommentArticleSnapshotAdapter implements CommentArticleSnapshotPort {
    private final ListContentByIdsUseCase contentByIds;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final IdentityAccountDirectory accounts;

    public CommentArticleSnapshotAdapter(
            ListContentByIdsUseCase contentByIds,
            GetViewerContentRatingUseCase viewerRatings,
            IdentityAccountDirectory accounts
    ) {
        this.contentByIds = contentByIds;
        this.viewerRatings = viewerRatings;
        this.accounts = accounts;
    }

    @Override
    public Map<Long, ArticleSnapshot> findByIds(Collection<Long> articleIds, Long viewerId) {
        if (articleIds == null || articleIds.isEmpty()) return Map.of();
        IdentityAccountView viewer = viewerId == null
                ? null
                : accounts.findById(viewerId).filter(IdentityAccountView::active).orElse(null);
        List<ContentFeedView.Item> items = contentByIds.listVisible(
                List.copyOf(articleIds), viewerRatings.viewerRating(viewer)
        );
        Map<Long, ArticleSnapshot> snapshots = new LinkedHashMap<>();
        for (ContentFeedView.Item item : items) {
            String coverUrl = item.cover() == null ? null : item.cover().url();
            String summary = item.summary() == null || item.summary().isBlank() ? null : item.summary().trim();
            String authorName = item.author() == null || item.author().displayName() == null
                    || item.author().displayName().isBlank() ? null : item.author().displayName();
            snapshots.put(Long.parseLong(item.id()), new ArticleSnapshot(coverUrl, summary, authorName));
        }
        return Map.copyOf(snapshots);
    }
}
