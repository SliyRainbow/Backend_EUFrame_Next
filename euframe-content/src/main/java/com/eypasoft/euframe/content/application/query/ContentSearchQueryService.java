package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ContentSearchQueryService implements SearchContentUseCase {

    private final ContentSearchReader reader;
    private final MediaAssetReader assets;
    private final MediaDeliveryPort delivery;
    /** 与 ContentFeedQueryService 同款：用户模块可以整个不部署，届时作者信息留空而不是让查询挂掉 */
    private final Optional<ArticleAuthorPort> authors;

    public ContentSearchQueryService(
            ContentSearchReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            Optional<ArticleAuthorPort> authors
    ) {
        this.reader = reader;
        this.assets = assets;
        this.delivery = delivery;
        this.authors = authors;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        if (keyword == null || keyword.isBlank()) return List.of();
        return reader.suggestions(keyword.trim(), Math.max(1, Math.min(size, 20)), viewerRating);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<ArticleType, PageResult<ContentSearchView.Item>> overview(String keyword, int size, ContentRating viewerRating) {
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        if (keyword == null || keyword.isBlank()) return Map.of();
        var grouped = reader.overview(keyword.trim(), pageSize, viewerRating);
        var ids = new LinkedHashSet<Long>();
        var authorIds = new LinkedHashSet<Long>();
        // 跨所有分组收集一次，而不是每组各查一遍——概览一次最多五组，那就是五倍往返
        grouped.values().forEach(page -> page.content().forEach(row -> {
            if (row.coverAssetId() != null) ids.add(row.coverAssetId());
            authorIds.add(row.authorId());
        }));
        var covers = assets.findAllById(ids);
        var authorDirectory = authorDirectory(authorIds);
        var result = new java.util.EnumMap<ArticleType, PageResult<ContentSearchView.Item>>(ArticleType.class);
        grouped.forEach((type, page) -> result.put(type, page.map(row -> toView(row, covers, authorDirectory))));
        return Map.copyOf(result);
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
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        PageResult<ContentSearchReader.SearchRow> rows = reader.search(
                keyword.trim(), type, new PageWindow(pageIndex, pageSize), popularFirst, viewerRating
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
    public PageResult<ContentSearchView.Item> byTag(String tag, String keyword, ArticleType type, int page, int size, ContentRating viewerRating) {
        if (tag == null || tag.isBlank() || tag.trim().length() > 60) {
            throw new com.eypasoft.euframe.common.exception.BusinessException(400, "标签名称无效");
        }
        return map(reader.findByTag(tag.trim().toLowerCase(java.util.Locale.ROOT), keyword == null ? "" : keyword.trim(),
                type, pageRequest(page, size), viewerRating));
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

    private PageWindow pageRequest(int page, int size) {
        int pageIndex = Math.max(0, page - 1);
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        return new PageWindow(pageIndex, pageSize);
    }

    private PageResult<ContentSearchView.Item> map(PageResult<ContentSearchReader.SearchRow> rows) {
        LinkedHashSet<Long> assetIds = new LinkedHashSet<>();
        LinkedHashSet<Long> authorIds = new LinkedHashSet<>();
        rows.content().forEach(row -> {
            if (row.coverAssetId() != null) assetIds.add(row.coverAssetId());
            authorIds.add(row.authorId());
        });
        Map<Long, MediaAsset> covers = assets.findAllById(assetIds);
        Map<Long, AuthorSummary> authorDirectory = authorDirectory(authorIds);
        return rows.map(row -> toView(row, covers, authorDirectory));
    }

    /** 一页一次批量查询；作者多半重复（同一作者的作品列表尤其），去重后往往只剩一个 id。 */
    private Map<Long, AuthorSummary> authorDirectory(Set<Long> authorIds) {
        return authors.map(port -> port.findByIds(authorIds)).orElseGet(Map::of);
    }

    private ContentSearchView.Item toView(
            ContentSearchReader.SearchRow row,
            Map<Long, MediaAsset> covers,
            Map<Long, AuthorSummary> authorDirectory
    ) {
        MediaAsset cover = row.coverAssetId() == null ? null : covers.get(row.coverAssetId());
        ContentFeedView.CoverView coverView = cover != null && cover.status() == MediaAssetStatus.READY && cover.kind() == MediaKind.IMAGE
                ? new ContentFeedView.CoverView(Long.toString(cover.id()), delivery.publicUrl(cover), cover.width(), cover.height()) : null;
        AuthorSummary author = authorDirectory.get(row.authorId());
        return new ContentSearchView.Item(
                row.id(), row.authorId(),
                author == null ? null : author.displayName(),
                author == null ? null : author.avatarUrl(),
                row.title(), row.summary(), coverView == null ? null : coverView.url(), row.type(), row.status(), row.rating(),
                row.tags(), row.viewCount(), row.likeCount(), row.createdAt(), row.updatedAt(),
                coverView == null ? null : coverView.width(), coverView == null ? null : coverView.height(),
                ContentCardPreview.from(row.preview(), coverView), row.commentCount(), row.favoriteCount(), row.publishedAt()
        );
    }
}
