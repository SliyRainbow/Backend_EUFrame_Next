package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface OwnedMediaAssetReader {
    List<SummaryRow> findOwned(Query query);

    Map<Long, SummaryRow> findOwnedByIds(long ownerId, Collection<Long> assetIds);

    record Query(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            Cursor cursor,
            int limit
    ) {
    }

    record Cursor(Instant createdAt, long id) {
    }

    record SummaryRow(
            long id,
            String originalFilename,
            MediaKind kind,
            String mimeType,
            long byteSize,
            Integer width,
            Integer height,
            Long durationMs,
            MediaAssetStatus status,
            Instant createdAt,
            boolean inUse
    ) {
    }
}
