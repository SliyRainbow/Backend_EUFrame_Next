package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;

public interface AuthorizeMediaAssetUseCase {
    MediaAsset readable(long assetId, boolean download, Long articleId, AuthenticatedAccount viewer);
    MediaDeliveryPort.Exposure exposure(MediaAsset asset);
}
