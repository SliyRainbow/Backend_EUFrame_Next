package com.eypasoft.euframe.content.adapter.out.persistence;

/**
 * 作品有效封面资产解析表达式：优先取文章显式配置的封面资产，缺省时与公共信息流保持一致，
 * 按作品类型回退至首集视频海报、首曲音乐封面或首张图集缩略图/原图。
 * SQL 片段里 {@code a} 指 {@code content.article}（或其外层投影别名）。
 */
final class EffectiveCoverSql {

    static final String EFFECTIVE_COVER_SQL = """
            COALESCE(a.cover_asset_id,
                CASE a.article_type
                    WHEN 'VIDEO' THEN (
                        SELECT e.poster_asset_id FROM content.video_episode e
                        WHERE e.article_id = a.id ORDER BY e.position, e.id LIMIT 1
                    )
                    WHEN 'MUSIC' THEN (
                        SELECT t.cover_asset_id FROM content.music_track t
                        WHERE t.article_id = a.id ORDER BY t.position, t.id LIMIT 1
                    )
                    WHEN 'GALLERY' THEN (
                        SELECT COALESCE(i.thumbnail_asset_id, i.image_asset_id) FROM content.gallery_image i
                        WHERE i.article_id = a.id ORDER BY i.position, i.id LIMIT 1
                    )
                    ELSE NULL
                END
            )""";

    private EffectiveCoverSql() { }
}
