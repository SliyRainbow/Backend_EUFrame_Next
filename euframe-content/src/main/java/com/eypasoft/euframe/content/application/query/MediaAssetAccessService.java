package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import com.eypasoft.euframe.content.application.port.out.ContentDownloadReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class MediaAssetAccessService implements MediaAssetAccessReader {
    private final MediaAssetVisibilityPort visibility;
    private final ContentBodyPolicyPort bodies;
    private final ContentBodyAccessService access;
    private final ContentDownloadReader downloads;
    private final ContentAccessPolicy policy;

    public MediaAssetAccessService(MediaAssetVisibilityPort visibility, ContentBodyPolicyPort bodies,
                                   ContentBodyAccessService access, ContentDownloadReader downloads, ContentAccessPolicy policy) {
        this.visibility = visibility;
        this.bodies = bodies;
        this.access = access;
        this.downloads = downloads;
        this.policy = policy;
    }

    @Override
    public boolean isReadableAt(long assetId, ContentRating rating) {
        return isReadableBy(assetId, rating, null);
    }

    @Override
    public boolean isReadableBy(long assetId, ContentRating rating, Long viewerId) {
        if (assetId <= 0) return false;
        ResolverSlot resolver = new ResolverSlot(viewerId);
        return allowed(assetId, rating, viewerId, resolver) || isDownloadableBy(assetId, rating, viewerId, null, resolver);
    }

    @Override
    public boolean isDownloadableBy(long assetId, ContentRating rating, Long viewerId) {
        return isDownloadableBy(assetId, rating, viewerId, null);
    }

    @Override
    public boolean isDownloadableBy(long assetId, ContentRating rating, Long viewerId, Long articleId) {
        return isDownloadableBy(assetId, rating, viewerId, articleId, new ResolverSlot(viewerId));
    }

    private boolean isDownloadableBy(long assetId, ContentRating rating, Long viewerId, Long articleId, ResolverSlot resolverSlot) {
        if (assetId <= 0) return false;
        var references = downloads.readableReferences(assetId, rating, articleId, viewerId);
        if (references.isEmpty()) return false;
        var readable = policy.readableIds(references.stream().map(ContentDownloadReader.Permission::articleId).distinct().toList(), viewerId);
        List<ContentDownloadReader.Permission> gatedCandidates = new ArrayList<>();
        for (var reference : references) {
            if (!readable.contains(reference.articleId())) continue;
            if (reference.policy().permits(Set.of())) return true;
            if (viewerId != null && viewerId > 0) {
                if (viewerId == reference.authorId() && reference.policy().permits(ContentBodyAccessService.ALL_GRANTS)) {
                    return true;
                }
                if (!reference.policy().requirements().isEmpty()) {
                    gatedCandidates.add(reference);
                }
            }
        }
        return matchesGatedDownload(gatedCandidates, viewerId, resolverSlot);
    }

    @Override
    public AccessDecision evaluateReadAccess(long assetId, ContentRating viewerRating, Long viewerId,
                                             ContentRating guestRating) {
        if (assetId <= 0) return new AccessDecision(false, false);
        ContentRating effectiveViewerRating = ContentRating.orDefault(viewerRating);
        ContentRating effectiveGuestRating = ContentRating.orDefault(guestRating);
        ContentRating queryRating = effectiveViewerRating.allows(effectiveGuestRating)
                ? effectiveViewerRating : effectiveGuestRating;
        var references = visibility.readableReferences(assetId, queryRating, viewerId);
        var articleIds = references.stream()
                .map(MediaAssetVisibilityPort.Reference::articleId)
                .filter(id -> id > 0)
                .distinct()
                .toList();
        var readable = policy.readableIdsWithGuest(articleIds, viewerId, effectiveGuestRating);

        boolean viewerAllowed = false;
        boolean guestAllowed = false;
        List<GatedBodyCandidate> gatedCandidates = new ArrayList<>();
        for (var reference : references) {
            if (reference.articleId() <= 0) {
                viewerAllowed = true;
                if (!reference.viewerScoped()) guestAllowed = true;
                if (guestAllowed) return new AccessDecision(true, true);
                continue;
            }
            boolean viewerArticle = readable.forViewer().contains(reference.articleId());
            boolean guestArticle = !reference.viewerScoped() && readable.forGuest().contains(reference.articleId());
            if (!viewerArticle && !guestArticle) continue;
            if (reference.bodyHtml() == null || reference.inlinePublic()) {
                if (viewerArticle) viewerAllowed = true;
                if (guestArticle) guestAllowed = true;
            } else {
                var alternatives = bodies.assetRestrictions(reference.bodyHtml(), assetId);
                if (alternatives.stream().anyMatch(Set::isEmpty)) {
                    if (viewerArticle) viewerAllowed = true;
                    if (guestArticle) guestAllowed = true;
                } else if (viewerArticle && !viewerAllowed && viewerId != null && viewerId > 0 && !alternatives.isEmpty()) {
                    if (viewerId == reference.authorId()
                            && alternatives.stream().anyMatch(ContentBodyAccessService.ALL_GRANTS::containsAll)) {
                        viewerAllowed = true;
                    } else {
                        var required = alternatives.stream().flatMap(Set::stream).collect(Collectors.toSet());
                        gatedCandidates.add(new GatedBodyCandidate(reference, alternatives, required));
                    }
                }
            }
            if (viewerAllowed && guestAllowed) return new AccessDecision(true, true);
        }
        ResolverSlot resolverSlot = new ResolverSlot(viewerId);
        if (!viewerAllowed && matchesGatedBody(gatedCandidates, viewerId, resolverSlot)) {
            viewerAllowed = true;
        }
        if (viewerAllowed) return new AccessDecision(true, guestAllowed);
        return evaluateDownloadAccess(assetId, effectiveViewerRating, viewerId, effectiveGuestRating, resolverSlot);
    }

    private AccessDecision evaluateDownloadAccess(long assetId, ContentRating viewerRating, Long viewerId,
                                                  ContentRating guestRating, ResolverSlot resolverSlot) {
        ContentRating queryRating = viewerRating.allows(guestRating) ? viewerRating : guestRating;
        var references = downloads.readableReferences(assetId, queryRating, null, viewerId);
        if (references.isEmpty()) return new AccessDecision(false, false);
        var articleIds = references.stream().map(ContentDownloadReader.Permission::articleId).distinct().toList();
        var readable = policy.readableIdsWithGuest(articleIds, viewerId, guestRating);
        boolean viewerAllowed = false;
        boolean guestAllowed = false;
        List<ContentDownloadReader.Permission> gatedCandidates = new ArrayList<>();
        for (var reference : references) {
            boolean viewerArticle = readable.forViewer().contains(reference.articleId());
            boolean guestArticle = readable.forGuest().contains(reference.articleId());
            if (!viewerArticle && !guestArticle) continue;
            if (guestArticle && reference.policy().permits(Set.of())) {
                guestAllowed = true;
                if (viewerArticle) viewerAllowed = true;
            }
            if (viewerArticle && !viewerAllowed) {
                if (reference.policy().permits(Set.of())) {
                    viewerAllowed = true;
                } else if (viewerId != null && viewerId > 0) {
                    if (viewerId == reference.authorId() && reference.policy().permits(ContentBodyAccessService.ALL_GRANTS)) {
                        viewerAllowed = true;
                    } else if (!reference.policy().requirements().isEmpty()) {
                        gatedCandidates.add(reference);
                    }
                }
            }
            if (viewerAllowed && guestAllowed) return new AccessDecision(true, true);
        }
        if (!viewerAllowed && matchesGatedDownload(gatedCandidates, viewerId, resolverSlot)) {
            viewerAllowed = true;
        }
        return viewerAllowed ? new AccessDecision(true, guestAllowed) : new AccessDecision(false, false);
    }

    private boolean allowed(long assetId, ContentRating rating, Long viewerId, ResolverSlot resolverSlot) {
        if (assetId <= 0) return false;
        var references = visibility.readableReferences(assetId, ContentRating.orDefault(rating), viewerId);
        if (references.isEmpty()) return false;
        var readable = policy.readableIds(references.stream().map(MediaAssetVisibilityPort.Reference::articleId)
                .filter(id -> id > 0).distinct().toList(), viewerId);
        List<GatedBodyCandidate> gatedCandidates = new ArrayList<>();
        for (var reference : references) {
            if (reference.articleId() > 0 && !readable.contains(reference.articleId())) continue;
            if (reference.bodyHtml() == null || reference.inlinePublic()) return true;
            var alternatives = bodies.assetRestrictions(reference.bodyHtml(), assetId);
            if (alternatives.stream().anyMatch(Set::isEmpty)) return true;
            if (viewerId != null && viewerId > 0 && !alternatives.isEmpty()) {
                if (viewerId == reference.authorId()
                        && alternatives.stream().anyMatch(ContentBodyAccessService.ALL_GRANTS::containsAll)) {
                    return true;
                }
                var required = alternatives.stream().flatMap(Set::stream).collect(Collectors.toSet());
                gatedCandidates.add(new GatedBodyCandidate(reference, alternatives, required));
            }
        }
        return matchesGatedBody(gatedCandidates, viewerId, resolverSlot);
    }

    private boolean matchesGatedBody(List<GatedBodyCandidate> candidates, Long viewerId, ResolverSlot resolverSlot) {
        if (candidates.isEmpty() || viewerId == null || viewerId <= 0) return false;
        ContentBodyAccessService.GrantResolver resolver = resolverSlot.get();
        List<Long> replyArticleIds = candidates.stream()
                .filter(candidate -> candidate.required().contains("reply") && viewerId != candidate.reference().authorId())
                .map(candidate -> candidate.reference().articleId())
                .distinct()
                .toList();
        resolver.prefetchComments(replyArticleIds);
        for (var candidate : candidates) {
            var granted = resolver.grants(candidate.reference().articleId(), candidate.reference().authorId(), candidate.required());
            if (candidate.alternatives().stream().anyMatch(granted::containsAll)) return true;
        }
        return false;
    }

    private boolean matchesGatedDownload(List<ContentDownloadReader.Permission> candidates, Long viewerId, ResolverSlot resolverSlot) {
        if (candidates.isEmpty() || viewerId == null || viewerId <= 0) return false;
        ContentBodyAccessService.GrantResolver resolver = resolverSlot.get();
        List<Long> replyArticleIds = candidates.stream()
                .filter(candidate -> candidate.policy().requirements().contains("reply") && viewerId != candidate.authorId())
                .map(ContentDownloadReader.Permission::articleId)
                .distinct()
                .toList();
        resolver.prefetchComments(replyArticleIds);
        for (var candidate : candidates) {
            var granted = resolver.grants(candidate.articleId(), candidate.authorId(), candidate.policy().requirements());
            if (candidate.policy().permits(granted)) return true;
        }
        return false;
    }

    private record GatedBodyCandidate(MediaAssetVisibilityPort.Reference reference,
                                      List<Set<String>> alternatives,
                                      Set<String> required) { }

    private final class ResolverSlot {
        private final Long viewerId;
        private ContentBodyAccessService.GrantResolver resolver;

        private ResolverSlot(Long viewerId) {
            this.viewerId = viewerId;
        }

        private ContentBodyAccessService.GrantResolver get() {
            if (resolver == null) resolver = access.resolver(viewerId);
            return resolver;
        }
    }
}
