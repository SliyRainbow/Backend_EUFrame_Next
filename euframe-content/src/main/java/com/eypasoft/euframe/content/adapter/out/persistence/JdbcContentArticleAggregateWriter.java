package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Map;

/**
 * 作品行之外的全部组成：标签、子分类、正文插图，以及按品类分派的内容子表。
 *
 * <p>品类分派用密封写模型的 switch，新增品类漏了分支会直接编译失败。</p>
 */
final class JdbcContentArticleAggregateWriter {

    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcArticleTagWriter tags;
    private final JdbcArticleDownloadWriter downloads;
    private final JdbcArticleBodyImageWriter bodyImages;
    private final JdbcVideoContentWriter video;
    private final JdbcMusicContentWriter music;
    private final JdbcGalleryContentWriter gallery;
    private final JdbcGameContentWriter game;
    private final JdbcLiteratureContentWriter literature;

    JdbcContentArticleAggregateWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.downloads = new JdbcArticleDownloadWriter(jdbc);
        this.tags = new JdbcArticleTagWriter(jdbc);
        this.bodyImages = new JdbcArticleBodyImageWriter(jdbc);
        JdbcContentTextAttachmentWriter textAttachments = new JdbcContentTextAttachmentWriter(jdbc);
        this.video = new JdbcVideoContentWriter(jdbc, textAttachments);
        this.music = new JdbcMusicContentWriter(jdbc, textAttachments);
        this.gallery = new JdbcGalleryContentWriter(jdbc);
        this.game = new JdbcGameContentWriter(jdbc);
        this.literature = new JdbcLiteratureContentWriter(jdbc);
    }

    void writeNew(long articleId, ContentArticleWriteModel model) {
        tags.write(articleId, model.tags());
        writeTaxonomy(articleId, model.type(), model.taxonomy());
        bodyImages.insert(articleId, model.bodyImageAssetIds());
        switch (model.content()) {
            case ContentArticleWriteModel.VideoWriteModel content -> video.insert(articleId, content);
            case ContentArticleWriteModel.MusicWriteModel content -> music.insert(articleId, content);
            case ContentArticleWriteModel.GalleryWriteModel content -> gallery.insert(articleId, content);
            case ContentArticleWriteModel.GameWriteModel content -> game.insert(articleId, content);
            case ContentArticleWriteModel.LiteratureWriteModel content -> literature.insert(articleId, content, published(model));
        }
        downloads.write(articleId, model.downloads());
    }

    void replace(long articleId, ContentArticleWriteModel model) {
        jdbc.update("DELETE FROM content.article_tag WHERE article_id = :articleId", Map.of("articleId", articleId));
        tags.write(articleId, model.tags());
        jdbc.update("DELETE FROM content.article_taxonomy WHERE article_id = :articleId", Map.of("articleId", articleId));
        writeTaxonomy(articleId, model.type(), model.taxonomy());
        bodyImages.replace(articleId, model.bodyImageAssetIds());
        switch (model.content()) {
            case ContentArticleWriteModel.VideoWriteModel content -> video.replace(articleId, content);
            case ContentArticleWriteModel.MusicWriteModel content -> music.replace(articleId, content);
            case ContentArticleWriteModel.GalleryWriteModel content -> gallery.replace(articleId, content);
            case ContentArticleWriteModel.GameWriteModel content -> game.replace(articleId, content);
            case ContentArticleWriteModel.LiteratureWriteModel content -> literature.replace(articleId, content, published(model));
        }
        downloads.write(articleId, model.downloads());
    }

    private static boolean published(ContentArticleWriteModel model) {
        return model.status() == ArticleStatus.PUBLISHED;
    }

    private void writeTaxonomy(
            long articleId, ArticleType type, List<ContentArticleWriteModel.TaxonomyAssignment> assignments
    ) {
        if (assignments.isEmpty()) return;
        MapSqlParameterSource[] batch = assignments.stream()
                .map(assignment -> new MapSqlParameterSource()
                        .addValue("articleId", articleId)
                        .addValue("articleType", type.name())
                        .addValue("termId", assignment.termId())
                        .addValue("position", assignment.position()))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
                INSERT INTO content.article_taxonomy (article_id, article_type, term_id, position)
                VALUES (:articleId, :articleType, :termId, :position)
                """, batch);
    }
}
