package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Viewer-dependent decisions are deliberately kept outside article and export caches. */
@Service
public class ContentBodyAccessService {
    static final Set<String> ALL_GRANTS = Set.of("signin", "reply", "pass");

    private final ContentBodyPolicyPort bodies;
    private final ArticleParticipationPort participation;
    private final ViewerAccessPassPort passes;

    public ContentBodyAccessService(ContentBodyPolicyPort bodies, ArticleParticipationPort participation,
                                    ViewerAccessPassPort passes) {
        this.bodies = bodies;
        this.participation = participation;
        this.passes = passes;
    }

    public GrantResolver resolver(Long viewerId) {
        return new GrantResolver(viewerId, null);
    }

    public GrantResolver resolver(Long viewerId, Set<Long> commentedIds) {
        return new GrantResolver(viewerId, commentedIds == null ? null : Set.copyOf(commentedIds));
    }

    public String readable(long articleId, long authorId, Long viewerId, String html) {
        return resolver(viewerId).readable(articleId, authorId, html);
    }

    public boolean canReadAll(long articleId, long authorId, Long viewerId, Iterable<String> htmlBodies) {
        Set<String> required = new HashSet<>();
        htmlBodies.forEach(html -> required.addAll(bodies.restrictions(html)));
        return grants(articleId, authorId, viewerId, required).containsAll(required);
    }

    public Set<String> grants(long articleId, long authorId, Long viewerId, Set<String> required) {
        return resolver(viewerId).grants(articleId, authorId, required);
    }

    public ContentArticleDetailView.DownloadsView downloads(long articleId, long authorId, Long viewerId,
                                                           ContentArticleDetailView.DownloadsView view) {
        return resolver(viewerId).downloads(articleId, authorId, view);
    }

    /** Request-scoped resolver that lazily memoizes the viewer's pass state and caches or prefetches comment checks. */
    public final class GrantResolver {
        private final Long viewerId;
        private final Set<Long> prefetchedCommentedIds;
        private final Map<Long, Boolean> commentedByArticle = new HashMap<>();
        private Boolean activePass;

        private GrantResolver(Long viewerId, Set<Long> prefetchedCommentedIds) {
            this.viewerId = viewerId;
            this.prefetchedCommentedIds = prefetchedCommentedIds;
        }

        public String readable(long articleId, long authorId, String html) {
            Set<String> required = bodies.restrictions(html);
            if (required.isEmpty()) return html;
            return bodies.gate(html, grants(articleId, authorId, required));
        }

        public ContentArticleDetailView.DownloadsView downloads(long articleId, long authorId,
                                                               ContentArticleDetailView.DownloadsView view) {
            if (view == null) return null;
            Set<String> required = new HashSet<>(view.ebookPolicy().requirements());
            view.resources().forEach(resource -> required.addAll(resource.policy().requirements()));
            Set<String> granted = grants(articleId, authorId, required);
            return new ContentArticleDetailView.DownloadsView(view.resources().stream().map(resource ->
                    new ContentArticleDetailView.DownloadResourceView(resource.assetId(), resource.filename(),
                            resource.kind(), resource.byteSize(), resource.policy(), resource.policy().permits(granted)))
                    .toList(), view.ebookPolicy(), view.ebookPolicy().permits(granted));
        }

        public void prefetchComments(Collection<Long> articleIds) {
            if (prefetchedCommentedIds != null || viewerId == null || viewerId <= 0
                    || articleIds == null || articleIds.isEmpty()) {
                return;
            }
            List<Long> missing = articleIds.stream()
                    .filter(id -> id != null && id > 0 && !commentedByArticle.containsKey(id))
                    .distinct()
                    .toList();
            if (missing.isEmpty()) return;
            if (missing.size() == 1) {
                long articleId = missing.getFirst();
                commentedByArticle.put(articleId, participation.hasVisibleComment(articleId, viewerId));
                return;
            }
            Set<Long> commented = participation.commentedArticleIds(missing, viewerId);
            for (Long articleId : missing) {
                commentedByArticle.put(articleId, commented.contains(articleId));
            }
        }

        public Set<String> grants(long articleId, long authorId, Set<String> required) {
            if (required.isEmpty() || viewerId == null || viewerId <= 0) return Set.of();
            if (viewerId == authorId) return ALL_GRANTS;
            Set<String> granted = new HashSet<>();
            granted.add("signin");
            if (required.contains("reply") && hasCommented(articleId)) granted.add("reply");
            if (required.contains("pass") && hasActivePass()) granted.add("pass");
            return Set.copyOf(granted);
        }

        private boolean hasCommented(long articleId) {
            if (prefetchedCommentedIds != null) return prefetchedCommentedIds.contains(articleId);
            return commentedByArticle.computeIfAbsent(articleId, id -> participation.hasVisibleComment(id, viewerId));
        }

        private boolean hasActivePass() {
            if (activePass == null) activePass = passes.activePassRating(viewerId).isPresent();
            return activePass;
        }
    }
}
