package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;

import java.util.List;

public interface ContentDownloadReader {
    ContentDownloadSettings settings(long articleId);

    List<Permission> readableReferences(long assetId, ContentRating rating, Long articleId);

    record Permission(long articleId, long authorId, DownloadPolicy policy) { }
}
