package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;

/** Viewer-dependent decisions are deliberately kept outside article and export caches. */
@Service
public class ContentBodyAccessService {
    private final ContentBodyPolicyPort bodies;
    private final ArticleParticipationPort participation;
    private final ViewerAccessPassPort passes;

    public ContentBodyAccessService(ContentBodyPolicyPort bodies, ArticleParticipationPort participation,
                                    ViewerAccessPassPort passes) {
        this.bodies = bodies;
        this.participation = participation;
        this.passes = passes;
    }

    public String readable(long articleId, long authorId, Long viewerId, String html) {
        Set<String> required = bodies.restrictions(html);
        if (required.isEmpty()) return html;
        return bodies.gate(html, grants(articleId, authorId, viewerId, required));
    }

    public boolean canReadAll(long articleId, long authorId, Long viewerId, Iterable<String> htmlBodies) {
        Set<String> required = new HashSet<>();
        htmlBodies.forEach(html -> required.addAll(bodies.restrictions(html)));
        return grants(articleId, authorId, viewerId, required).containsAll(required);
    }

    public Set<String> grants(long articleId, long authorId, Long viewerId, Set<String> required) {
        if (required.isEmpty() || viewerId == null || viewerId <= 0) return Set.of();
        if (viewerId == authorId) return Set.of("signin", "reply", "pass");
        Set<String> granted = new HashSet<>();
        granted.add("signin");
        if (required.contains("reply") && participation.hasVisibleComment(articleId, viewerId)) granted.add("reply");
        if (required.contains("pass") && passes.activePassRating(viewerId).isPresent()) granted.add("pass");
        return Set.copyOf(granted);
    }

    public ContentArticleDetailView.DownloadsView downloads(long articleId, long authorId, Long viewerId,
                                                           ContentArticleDetailView.DownloadsView view) {
        if (view == null) return null;
        Set<String> required = new HashSet<>(view.ebookPolicy().requirements());
        view.resources().forEach(resource -> required.addAll(resource.policy().requirements()));
        Set<String> granted = grants(articleId, authorId, viewerId, required);
        return new ContentArticleDetailView.DownloadsView(view.resources().stream().map(resource ->
                new ContentArticleDetailView.DownloadResourceView(resource.assetId(), resource.filename(),
                        resource.kind(), resource.byteSize(), resource.policy(), resource.policy().permits(granted)))
                .toList(), view.ebookPolicy(), view.ebookPolicy().permits(granted));
    }
}
