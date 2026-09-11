package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Service
public class ContentSearchQueryService implements SearchContentUseCase {
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;

    private final ContentSearchReader reader;
    private final MediaAssetReader assets;
    private final MediaDeliveryPort delivery;

    public ContentSearchQueryService(
            ContentSearchReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery
    ) {
        this.reader = reader;
        this.assets = assets;
        this.delivery = delivery;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        if (keyword == null || keyword.isBlank()) return List.of();
        return reader.suggestions(keyword.trim(), Math.max(1, Math.min(size, 20)), viewerRating);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> search(
            String keyword,
            ArticleType type,
            int page,
            int size,
            boolean popularFirst,
            ContentRating viewerRating
    ) {
        if (keyword == null || keyword.isBlank()) return PageResult.empty(0, Math.max(1, size));
        int pageIndex = Math.max(0, page - 1);
        int pageSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        Page<ContentSearchReader.SearchRow> rows = reader.search(
                keyword.trim(), type, PageRequest.of(pageIndex, pageSize), popularFirst, viewerRating
        );
        return map(rows);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> byAuthor(long authorId, ArticleType type, int page, int size, ContentRating viewerRating) {
        return map(reader.findByAuthor(authorId, type, pageRequest(page, size), viewerRating));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> ownedBy(long ownerId, ArticleType type, int page, int size) {
        return map(reader.findOwned(ownerId, type, pageRequest(page, size)));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> favorites(long ownerId, Long viewerId, int page, int size, ContentRating viewerRating) {
        return map(reader.findFavorites(ownerId, viewerId, pageRequest(page, size), viewerRating));
    }

    private PageRequest pageRequest(int page, int size) {
        int pageIndex = Math.max(0, page - 1);
        int pageSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        return PageRequest.of(pageIndex, pageSize);
    }

    private PageResult<ContentSearchView.Item> map(Page<ContentSearchReader.SearchRow> rows) {
        LinkedHashSet<Long> assetIds = new LinkedHashSet<>();
        rows.forEach(row -> { if (row.coverAssetId() != null) assetIds.add(row.coverAssetId()); });
        Map<Long, MediaAsset> covers = assets.findAllById(assetIds);
        Page<ContentSearchView.Item> mapped = rows.map(row -> toView(row, covers));
        return new PageResult<>(mapped.getContent(), mapped.getTotalElements(), mapped.getTotalPages(),
                mapped.getNumber(), mapped.getSize(), mapped.isFirst(), mapped.isLast(), mapped.isEmpty(),
                mapped.getNumberOfElements());
    }

    private ContentSearchView.Item toView(
            ContentSearchReader.SearchRow row,
            Map<Long, MediaAsset> covers
    ) {
        MediaAsset cover = row.coverAssetId() == null ? null : covers.get(row.coverAssetId());
        String coverUrl = cover != null && cover.status() == MediaAssetStatus.READY && cover.kind() == MediaKind.IMAGE
                ? delivery.publicUrl(cover) : null;
        return new ContentSearchView.Item(
                row.id(), row.authorId(), row.title(), row.summary(), coverUrl, row.type(), row.status(), row.rating(),
                row.tags(), row.viewCount(), row.likeCount(), row.createdAt(), row.updatedAt()
        );
    }
}
