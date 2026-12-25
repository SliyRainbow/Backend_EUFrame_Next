package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 按归属用户与可见性上下文读取已登记媒体资产目录的出站端口。
 */
public interface OwnedMediaAssetReader {
    List<SummaryRow> findOwned(Query query);

    List<SummaryRow> findTopicImages(long topicId, long operatorId, ForumImageCatalog.Scope scope,
                                     String keyword, Cursor cursor, int limit);

    int lockPublicImages(long ownerId, Collection<Long> assetIds);

    Map<Long, SummaryRow> findOwnedByIds(long ownerId, Collection<Long> assetIds);

    record Query(
            long ownerId,
            List<MediaKind> kinds,
            MediaAssetStatus status,
            String keyword,
            Long scopedArticleId,
            boolean authorWorkOnly,
            Cursor cursor,
            int limit
    ) {
        public Query {
            kinds = kinds == null ? List.of() : List.copyOf(kinds);
        }

        public Query(
                long ownerId,
                MediaKind kind,
                MediaAssetStatus status,
                Cursor cursor,
                int limit
        ) {
            this(ownerId, kind == null ? List.of() : List.of(kind), status, null, null, false, cursor, limit);
        }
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
            boolean inUse,
            boolean usedInArticle
    ) {
        public SummaryRow(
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
            this(id, originalFilename, kind, mimeType, byteSize, width, height, durationMs,
                    status, createdAt, inUse, false);
        }
    }
}
