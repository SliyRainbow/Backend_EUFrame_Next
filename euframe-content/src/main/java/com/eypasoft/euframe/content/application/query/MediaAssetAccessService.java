package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import com.eypasoft.euframe.content.application.port.out.ContentDownloadReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.stream.Collectors;

@Service
public class MediaAssetAccessService implements MediaAssetAccessReader {
    private final MediaAssetVisibilityPort visibility;
    private final ContentBodyPolicyPort bodies;
    private final ContentBodyAccessService access;
    private final ContentDownloadReader downloads;

    public MediaAssetAccessService(MediaAssetVisibilityPort visibility, ContentBodyPolicyPort bodies,
                                   ContentBodyAccessService access, ContentDownloadReader downloads) {
        this.visibility = visibility;
        this.bodies = bodies;
        this.access = access;
        this.downloads = downloads;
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
        for (var reference : downloads.readableReferences(assetId, rating, articleId)) {
            var granted = access.grants(reference.articleId(), reference.authorId(), viewerId, reference.policy().requirements());
            if (reference.policy().permits(granted)) return true;
        }
        return false;
    }

    private boolean allowed(long assetId, ContentRating rating, Long viewerId) {
        if (assetId <= 0) return false;
        var references = visibility.readableReferences(assetId, rating == null ? ContentRating.GENERAL : rating);
        for (var reference : references) {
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
