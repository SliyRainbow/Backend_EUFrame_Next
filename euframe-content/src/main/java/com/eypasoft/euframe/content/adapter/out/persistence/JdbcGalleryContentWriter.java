package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 图集作品的组成：gallery_article 布局与有序图片（稳定 id 原位更新）。
 *
 * <p>缩略图列（thumbnail_asset_id）不由投稿写入：新图为空、展示端回退到原图；
 * 原位更新时图片没换就保留，换了图就清空，避免留下一张对不上的缩略图。</p>
 */
final class JdbcGalleryContentWriter {

    private final NamedParameterJdbcTemplate jdbc;

    JdbcGalleryContentWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(long articleId, ContentArticleWriteModel.GalleryWriteModel gallery) {
        jdbc.update("INSERT INTO content.gallery_article (article_id, layout_style) VALUES (:articleId, :layout)",
                Map.of("articleId", articleId, "layout", gallery.layout().name()));
        List<MapSqlParameterSource> inserts = new ArrayList<>(gallery.images().size());
        for (ContentArticleWriteModel.GalleryImageWriteModel image : gallery.images()) {
            if (image.imageId() != null) throw new BusinessException("创建图集时不能指定图片 ID");
            inserts.add(imageParameters(articleId, image));
        }
        insertImages(inserts);
    }

    void replace(long articleId, ContentArticleWriteModel.GalleryWriteModel gallery) {
        jdbc.update("UPDATE content.gallery_article SET layout_style = :layout WHERE article_id = :articleId",
                Map.of("articleId", articleId, "layout", gallery.layout().name()));
        replaceImages(articleId, gallery.images());
    }

    void replaceImages(long articleId, List<ContentArticleWriteModel.GalleryImageWriteModel> images) {
        Set<Long> retained = images.stream().map(ContentArticleWriteModel.GalleryImageWriteModel::imageId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.GALLERY_IMAGE, articleId, retained,
                "提交了不属于当前图集的图片 ID");
        if (!retained.isEmpty()) {
            jdbc.update("""
                    UPDATE content.gallery_image
                    SET position = position + :offset
                    WHERE article_id = :articleId AND id IN (:ids)
                    """, new MapSqlParameterSource().addValue("offset", JdbcChildRows.TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId).addValue("ids", retained));
        }
        List<MapSqlParameterSource> inserts = new ArrayList<>();
        List<MapSqlParameterSource> updates = new ArrayList<>();
        for (ContentArticleWriteModel.GalleryImageWriteModel image : images) {
            if (image.imageId() == null) {
                inserts.add(imageParameters(articleId, image));
            } else {
                updates.add(imageParameters(articleId, image).addValue("imageId", image.imageId()));
            }
        }
        updateImages(updates);
        insertImages(inserts);
    }

    private void insertImages(List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return;
        jdbc.batchUpdate("""
                INSERT INTO content.gallery_image (article_id, image_asset_id, position, title, caption, alt_text)
                VALUES (:articleId, :imageAssetId, :position, :title, :caption, :altText)
                """, rows.toArray(MapSqlParameterSource[]::new));
    }

    private void updateImages(List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return;
        int[] updated = jdbc.batchUpdate("""
                UPDATE content.gallery_image
                SET thumbnail_asset_id = CASE WHEN image_asset_id = :imageAssetId THEN thumbnail_asset_id END,
                    image_asset_id = :imageAssetId, position = :position,
                    title = :title, caption = :caption, alt_text = :altText
                WHERE id = :imageId AND article_id = :articleId
                """, rows.toArray(MapSqlParameterSource[]::new));
        if (updated.length != rows.size()) throw new BusinessException(409, "图集图片在编辑期间已发生变化");
        for (int count : updated) {
            if (count != 1) throw new BusinessException(409, "图集图片在编辑期间已发生变化");
        }
    }

    private MapSqlParameterSource imageParameters(long articleId, ContentArticleWriteModel.GalleryImageWriteModel image) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("imageAssetId", image.imageAssetId())
                .addValue("position", image.position()).addValue("title", image.title())
                .addValue("caption", image.caption()).addValue("altText", image.altText());
    }
}
