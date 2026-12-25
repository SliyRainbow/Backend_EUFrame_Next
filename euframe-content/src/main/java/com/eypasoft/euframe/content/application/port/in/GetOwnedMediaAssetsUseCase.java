package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;

import java.util.List;

public interface GetOwnedMediaAssetsUseCase {
    default MediaAssetCatalogView.Page list(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            String cursor,
            int size
    ) {
        return list(ownerId, kind, status, null, cursor, size);
    }

    MediaAssetCatalogView.Page list(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            String keyword,
            String cursor,
            int size
    );

    List<MediaAssetCatalogView.Summary> lookup(long ownerId, List<String> assetIds);
}
