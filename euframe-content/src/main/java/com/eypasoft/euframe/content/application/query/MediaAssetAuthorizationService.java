package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.AuthorizeMediaAssetUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import org.springframework.stereotype.Service;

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
        MediaAsset asset = assets.findById(assetId).orElse(null);
        if (asset == null || asset.status() != MediaAssetStatus.READY) return null;
        Long viewerId = viewer == null ? null : viewer.getId();
        if (viewer != null && ("ADMIN".equals(viewer.getRole()) || "EDITOR".equals(viewer.getRole()) || viewerId == asset.ownerId())) return asset;
        boolean permitted = download
                ? access.isDownloadableBy(assetId, ratings.viewerRating(viewer), viewerId, articleId)
                : access.isReadableBy(assetId, ratings.viewerRating(viewer), viewerId);
        return permitted ? asset : null;
    }

    @Override
    public MediaDeliveryPort.Exposure exposure(MediaAsset asset) {
        return access.isReadableAt(asset.id(), ratings.viewerRating(null))
                ? MediaDeliveryPort.Exposure.PUBLIC : MediaDeliveryPort.Exposure.RESTRICTED;
    }
}
