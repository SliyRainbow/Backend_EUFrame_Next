package com.eypasoft.euframe.content.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Map;

/**
 * 正文插图的登记：content.article_asset 里角色为 BODY_IMAGE 的行，由 sync_media_article_asset 触发器
 * 同步进 article_media，媒体鉴权据此放行读者。
 *
 * <p>它是正文的派生物，作者保存与审核员修订都按正文整组重建；
 * 审核附件的增删（ATTACHMENT/SOURCE/DOWNLOAD/PROMOTION）不碰这一组。</p>
 */
final class JdbcArticleBodyImageWriter {

    static final String ROLE = "BODY_IMAGE";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcArticleBodyImageWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @param assetIds 正文里的本站插图，按出现顺序、已去重 */
    void replace(long articleId, List<Long> assetIds) {
        jdbc.update("DELETE FROM content.article_asset WHERE article_id = :articleId AND asset_role = :role",
                Map.of("articleId", articleId, "role", ROLE));
        insert(articleId, assetIds);
    }

    /** 新作品还没有任何登记，直接插入。 */
    void insert(long articleId, List<Long> assetIds) {
        if (assetIds.isEmpty()) return;
        MapSqlParameterSource[] rows = new MapSqlParameterSource[assetIds.size()];
        for (int position = 0; position < assetIds.size(); position++) {
            rows[position] = new MapSqlParameterSource()
                    .addValue("articleId", articleId).addValue("assetId", assetIds.get(position))
                    .addValue("role", ROLE).addValue("position", position);
        }
        jdbc.batchUpdate("""
                INSERT INTO content.article_asset (article_id, asset_id, asset_role, position)
                VALUES (:articleId, :assetId, :role, :position)
                """, rows);
    }
}
