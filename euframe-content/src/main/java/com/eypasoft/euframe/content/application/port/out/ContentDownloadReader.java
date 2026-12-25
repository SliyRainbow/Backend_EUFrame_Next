package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;

import java.util.List;

public interface ContentDownloadReader {
    ContentDownloadSettings settings(long articleId);

    default List<Permission> readableReferences(long assetId, ContentRating rating, Long articleId) {
        return readableReferences(assetId, rating, articleId, null);
    }

    List<Permission> readableReferences(long assetId, ContentRating rating, Long articleId, Long viewerId);

    record Permission(long articleId, long authorId, DownloadPolicy policy) { }
}
