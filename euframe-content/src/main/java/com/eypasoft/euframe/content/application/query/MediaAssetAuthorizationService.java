package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.AuthorizeMediaAssetUseCase;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import org.springframework.stereotype.Service;

import java.util.function.Predicate;

/** The same object-level policy protects grant issuance and the delivery of local bytes. */
@Service
public class MediaAssetAuthorizationService implements AuthorizeMediaAssetUseCase {
    private final MediaAssetReader assets;
    private final MediaAssetAccessReader access;
    private final GetViewerContentRatingUseCase ratings;

    public MediaAssetAuthorizationService(MediaAssetReader assets, MediaAssetAccessReader access, GetViewerContentRatingUseCase ratings) {
        this.assets = assets;
        this.access = access;
        this.ratings = ratings;
    }

    @Override
    public MediaAsset readable(long assetId, boolean download, Long articleId, AuthenticatedAccount viewer) {
        AuthorizedAsset authorized = authorize(assetId, download, articleId, viewer, asset -> false);
        return authorized == null ? null : authorized.asset();
    }

    @Override
    public MediaDeliveryPort.Exposure exposure(MediaAsset asset) {
        if (asset.publiclyReadable()) return MediaDeliveryPort.Exposure.PUBLIC;
        return access.isReadableAt(asset.id(), ratings.viewerRating(null))
                ? MediaDeliveryPort.Exposure.PUBLIC : MediaDeliveryPort.Exposure.RESTRICTED;
    }

    @Override
    public AuthorizedAsset authorize(long assetId, boolean download, Long articleId, AuthenticatedAccount viewer,
                                     Predicate<MediaAsset> needsExposure) {
        MediaAsset asset = assets.findById(assetId).orElse(null);
        if (asset == null || asset.status() != MediaAssetStatus.READY) return null;
        Long viewerId = viewer == null ? null : viewer.getId();
        boolean privileged = viewer != null
                && ("ADMIN".equals(viewer.getRole()) || "EDITOR".equals(viewer.getRole()) || viewerId == asset.ownerId());
        if (download) {
            boolean permitted = privileged
                    || access.isDownloadableBy(assetId, ratings.viewerRating(viewer), viewerId, articleId);
            if (!permitted) return null;
            boolean requireExposure = needsExposure != null && needsExposure.test(asset);
            return new AuthorizedAsset(asset, requireExposure ? exposure(asset) : null);
        }
        if (asset.publiclyReadable()) {
            boolean requireExposure = needsExposure != null && needsExposure.test(asset);
            return new AuthorizedAsset(asset, requireExposure ? MediaDeliveryPort.Exposure.PUBLIC : null);
        }
        if (privileged) {
            boolean requireExposure = needsExposure != null && needsExposure.test(asset);
            return new AuthorizedAsset(asset, requireExposure ? exposure(asset) : null);
        }
        if (viewer == null) {
            boolean permitted = access.isReadableBy(assetId, ratings.viewerRating(null), null);
            if (!permitted) return null;
            boolean requireExposure = needsExposure != null && needsExposure.test(asset);
            return new AuthorizedAsset(asset, requireExposure ? MediaDeliveryPort.Exposure.PUBLIC : null);
        }
        boolean requireExposure = needsExposure != null && needsExposure.test(asset);
        ContentRating viewerRating = ratings.viewerRating(viewer);
        if (!requireExposure) {
            return access.isReadableBy(assetId, viewerRating, viewerId)
                    ? new AuthorizedAsset(asset, null) : null;
        }
        MediaAssetAccessReader.AccessDecision decision = access.evaluateReadAccess(
                assetId, viewerRating, viewerId, ratings.viewerRating(null));
        if (!decision.readable()) return null;
        return new AuthorizedAsset(asset,
                decision.publiclyReadable() ? MediaDeliveryPort.Exposure.PUBLIC : MediaDeliveryPort.Exposure.RESTRICTED);
    }
}
