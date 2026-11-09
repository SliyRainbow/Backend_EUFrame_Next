package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;

/** Written within the article transaction, after the typed resources have been persisted. */
final class JdbcArticleDownloadWriter {
    private final NamedParameterJdbcTemplate jdbc;

    JdbcArticleDownloadWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void write(long articleId, ContentDownloadSettings settings) {
        if (settings == null) {
            // Older saved revisions have no download field. Preserve existing restrictions.
            jdbc.update("""
                    INSERT INTO content.article_download(article_id, asset_id, policy, position)
                    SELECT a.id, media.asset_id,
                        CASE WHEN a.body_html LIKE '%data-hide%' OR EXISTS (
                            SELECT 1 FROM content.literature_chapter ch WHERE ch.article_id=a.id AND ch.body_html LIKE '%data-hide%')
                            THEN 'DISABLED' ELSE 'ALLOW' END,
                        row_number() OVER (ORDER BY min(media.position), media.asset_id) - 1
                    FROM content.article_media media JOIN content.article a ON a.id=media.article_id WHERE a.id = :id
                      AND media.source_kind NOT IN ('ARTICLE_DOWNLOAD', 'ARTICLE_ASSET', 'LITERATURE_CHAPTER_IMAGE')
                    GROUP BY a.id, media.asset_id ON CONFLICT (article_id, asset_id) DO NOTHING
                    """, Map.of("id", articleId));
            return;
        }
        var ids = settings.resources().stream().map(ContentDownloadSettings.Resource::assetId).toList();
        jdbc.update("DELETE FROM content.article_download WHERE article_id = :id"
                        + (ids.isEmpty() ? "" : " AND asset_id NOT IN (:assets)"),
                new MapSqlParameterSource().addValue("id", articleId).addValue("assets", ids));
        var batch = new MapSqlParameterSource[settings.resources().size()];
        for (int i = 0; i < batch.length; i++) {
            var resource = settings.resources().get(i);
            batch[i] = new MapSqlParameterSource().addValue("id", articleId).addValue("asset", resource.assetId())
                    .addValue("policy", resource.policy().name()).addValue("position", i);
        }
        if (batch.length > 0) jdbc.batchUpdate("""
                INSERT INTO content.article_download(article_id, asset_id, policy, position)
                VALUES (:id, :asset, :policy, :position)
                ON CONFLICT (article_id, asset_id) DO UPDATE SET policy = EXCLUDED.policy, position = EXCLUDED.position
                WHERE (content.article_download.policy, content.article_download.position)
                    IS DISTINCT FROM (EXCLUDED.policy, EXCLUDED.position)
                """, batch);
        jdbc.update("UPDATE content.literature_article SET download_policy = :policy WHERE article_id = :id",
                Map.of("id", articleId, "policy", settings.ebookPolicy().name()));
    }
}
