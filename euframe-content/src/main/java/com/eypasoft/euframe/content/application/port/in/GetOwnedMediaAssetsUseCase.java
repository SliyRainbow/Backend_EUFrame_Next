package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.MediaAssetCatalogView;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.util.List;

public interface GetOwnedMediaAssetsUseCase {
    MediaAssetCatalogView.Page list(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            String cursor,
            int size
    );

    List<MediaAssetCatalogView.Summary> lookup(long ownerId, List<String> assetIds);
}
