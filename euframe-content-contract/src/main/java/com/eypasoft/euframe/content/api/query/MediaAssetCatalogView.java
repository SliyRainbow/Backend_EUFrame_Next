package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;

import java.time.Instant;
import java.util.List;

/** 媒体目录的分页视图，仅包含选择和预览所需的公开元数据。 */
public final class MediaAssetCatalogView {
    private MediaAssetCatalogView() {
    }

    public record Page(List<Summary> items, String nextCursor) {
        public Page {
            items = List.copyOf(items);
        }
    }

    public record Summary(
            String id,
            String originalFilename,
            MediaKind kind,
            String mimeType,
            long byteSize,
            Integer width,
            Integer height,
            Long durationMs,
            MediaAssetStatus status,
            Instant createdAt,
            boolean previewable,
            boolean inUse
    ) {
    }
}
