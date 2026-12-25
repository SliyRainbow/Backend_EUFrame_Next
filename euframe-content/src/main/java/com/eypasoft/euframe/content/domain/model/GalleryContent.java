package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.ArticleType;

import java.util.List;
import java.util.Objects;

public record GalleryContent(String layoutStyle, List<GalleryImage> images) implements ArticleContent {
    public GalleryContent {
        if (layoutStyle == null || layoutStyle.isBlank()) throw new IllegalArgumentException("gallery layout must not be blank");
        layoutStyle = layoutStyle.trim();
        images = List.copyOf(Objects.requireNonNull(images, "images"));
        if (images.stream().map(GalleryImage::position).distinct().count() != images.size()) {
            throw new IllegalArgumentException("gallery image positions must be unique");
        }
    }

    @Override
    public ArticleType type() {
        return ArticleType.GALLERY;
    }

    public record GalleryImage(long id, long imageAssetId, Long thumbnailAssetId, int position, String title, String caption, String altText) {
        public GalleryImage {
            if (id <= 0 || imageAssetId <= 0) throw new IllegalArgumentException("gallery image and asset IDs must be positive");
            if (thumbnailAssetId != null && thumbnailAssetId <= 0) throw new IllegalArgumentException("thumbnail asset ID must be positive");
            if (position < 0) throw new IllegalArgumentException("gallery image position must not be negative");
        }
    }
}
