package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import com.eypasoft.euframe.content.application.port.out.ContentDownloadReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.stereotype.Service;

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
        return allowed(assetId, rating, viewerId) || isDownloadableBy(assetId, rating, viewerId);
    }

    @Override
    public boolean isDownloadableBy(long assetId, ContentRating rating, Long viewerId) {
        return isDownloadableBy(assetId, rating, viewerId, null);
    }

    @Override
    public boolean isDownloadableBy(long assetId, ContentRating rating, Long viewerId, Long articleId) {
        if (assetId <= 0) return false;
        var references = downloads.readableReferences(assetId, rating, articleId, viewerId);
        var readable = policy.readableIds(references.stream().map(ContentDownloadReader.Permission::articleId).distinct().toList(), viewerId);
        for (var reference : references) {
            if (!readable.contains(reference.articleId())) continue;
            var granted = access.grants(reference.articleId(), reference.authorId(), viewerId, reference.policy().requirements());
            if (reference.policy().permits(granted)) return true;
        }
        return false;
    }

    @Override
    public AccessDecision evaluateReadAccess(long assetId, ContentRating viewerRating, Long viewerId,
                                             ContentRating guestRating) {
        if (assetId <= 0) return new AccessDecision(false, false);
        ContentRating effectiveViewerRating = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        ContentRating effectiveGuestRating = guestRating == null ? ContentRating.GENERAL : guestRating;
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
                } else if (viewerArticle && !viewerAllowed) {
                    var required = alternatives.stream().flatMap(Set::stream).collect(Collectors.toSet());
                    var granted = access.grants(reference.articleId(), reference.authorId(), viewerId, required);
                    if (alternatives.stream().anyMatch(granted::containsAll)) viewerAllowed = true;
                }
            }
            if (viewerAllowed && guestAllowed) return new AccessDecision(true, true);
        }
        if (viewerAllowed) return new AccessDecision(true, guestAllowed);
        return evaluateDownloadAccess(assetId, effectiveViewerRating, viewerId, effectiveGuestRating);
    }

    private AccessDecision evaluateDownloadAccess(long assetId, ContentRating viewerRating, Long viewerId,
                                                  ContentRating guestRating) {
        ContentRating queryRating = viewerRating.allows(guestRating) ? viewerRating : guestRating;
        var references = downloads.readableReferences(assetId, queryRating, null, viewerId);
        if (references.isEmpty()) return new AccessDecision(false, false);
        var articleIds = references.stream().map(ContentDownloadReader.Permission::articleId).distinct().toList();
        var readable = policy.readableIdsWithGuest(articleIds, viewerId, guestRating);
        boolean viewerAllowed = false;
        boolean guestAllowed = false;
        for (var reference : references) {
            boolean viewerArticle = readable.forViewer().contains(reference.articleId());
            boolean guestArticle = readable.forGuest().contains(reference.articleId());
            if (!viewerArticle && !guestArticle) continue;
            if (guestArticle && reference.policy().permits(Set.of())) {
                guestAllowed = true;
                if (viewerArticle) viewerAllowed = true;
            }
            if (viewerArticle && !viewerAllowed) {
                var granted = access.grants(reference.articleId(), reference.authorId(), viewerId, reference.policy().requirements());
                if (reference.policy().permits(granted)) viewerAllowed = true;
            }
            if (viewerAllowed && guestAllowed) return new AccessDecision(true, true);
        }
        return viewerAllowed ? new AccessDecision(true, guestAllowed) : new AccessDecision(false, false);
    }

    private boolean allowed(long assetId, ContentRating rating, Long viewerId) {
        if (assetId <= 0) return false;
        var references = visibility.readableReferences(assetId, rating == null ? ContentRating.GENERAL : rating, viewerId);
        var readable = policy.readableIds(references.stream().map(MediaAssetVisibilityPort.Reference::articleId)
                .filter(id -> id > 0).distinct().toList(), viewerId);
        for (var reference : references) {
            if (reference.articleId() > 0 && !readable.contains(reference.articleId())) continue;
            if (reference.bodyHtml() == null || reference.inlinePublic()) return true;
            var alternatives = bodies.assetRestrictions(reference.bodyHtml(), assetId);
            if (alternatives.stream().anyMatch(Set::isEmpty)) return true;
            var required = alternatives.stream().flatMap(Set::stream).collect(Collectors.toSet());
            var granted = access.grants(reference.articleId(), reference.authorId(), viewerId, required);
            if (alternatives.stream().anyMatch(granted::containsAll)) return true;
        }
        return false;
    }
}
