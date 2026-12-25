package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.MediaAsset;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

final class DownloadViewMapping {
    private DownloadViewMapping() { }

    static Set<Long> includeAssets(Collection<Long> playback, ContentDownloadSettings settings) {
        Set<Long> ids = new LinkedHashSet<>(playback);
        if (settings != null) settings.resources().forEach(resource -> ids.add(resource.assetId()));
        return ids;
    }

    static ContentArticleDetailView.DownloadsView assemble(ContentDownloadSettings settings, Map<Long, MediaAsset> assets) {
        if (settings == null) return null;
        return new ContentArticleDetailView.DownloadsView(settings.resources().stream().map(resource -> {
            var asset = assets.get(resource.assetId());
            return new ContentArticleDetailView.DownloadResourceView(Long.toString(resource.assetId()),
                    asset == null ? "" : asset.originalFilename(), asset == null ? "OTHER" : asset.kind().name(),
                    asset == null ? 0 : asset.byteSize(), resource.policy(), false);
        }).toList(), settings.ebookPolicy(), false);
    }
}
