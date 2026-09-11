package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAsset;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

public interface MediaAssetReader {
    Optional<MediaAsset> findById(long assetId);

    Map<Long, MediaAsset> findAllById(Collection<Long> assetIds);
}
