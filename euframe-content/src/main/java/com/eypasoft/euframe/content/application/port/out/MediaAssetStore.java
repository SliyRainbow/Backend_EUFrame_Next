package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAsset;

public interface MediaAssetStore extends MediaAssetReader {
    MediaAsset save(MediaAsset asset);
}
