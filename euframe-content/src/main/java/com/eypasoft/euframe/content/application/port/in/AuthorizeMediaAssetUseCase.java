package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;

import java.util.function.Predicate;

public interface AuthorizeMediaAssetUseCase {
    record AuthorizedAsset(MediaAsset asset, MediaDeliveryPort.Exposure exposure) { }

    MediaAsset readable(long assetId, boolean download, Long articleId, AuthenticatedAccount viewer);
    MediaDeliveryPort.Exposure exposure(MediaAsset asset);

    /**
     * Authorizes access to the asset and, when {@code needsExposure} returns {@code true} for the loaded asset,
     * resolves its gateway {@link MediaDeliveryPort.Exposure} in a single pass.
     */
    default AuthorizedAsset authorize(long assetId, boolean download, Long articleId, AuthenticatedAccount viewer,
                                      Predicate<MediaAsset> needsExposure) {
        MediaAsset asset = readable(assetId, download, articleId, viewer);
        if (asset == null) return null;
        MediaDeliveryPort.Exposure resolved = needsExposure != null && needsExposure.test(asset)
                ? exposure(asset) : null;
        return new AuthorizedAsset(asset, resolved);
    }
}
