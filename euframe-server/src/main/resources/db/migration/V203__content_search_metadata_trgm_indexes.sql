-- V203: 为内容检索及联想涉及的元数据表补充 GIN 三元组索引。
--
-- SearchKeywordPlan.buildSuggestionMatchPredicate 与 buildSingleTokenMatch 通过 UNION 子查询
-- 对 content.article_credit、content.music_track、content.music_article 与 content.game_article
-- 执行 ILIKE 子串匹配，补充 gin_trgm_ops 索引以避免各元数据表全表顺序扫描。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_article_credit_credited_name_trgm
    ON content.article_credit USING gin (credited_name public.gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_music_track_title_trgm
    ON content.music_track USING gin (title public.gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_music_track_artist_trgm
    ON content.music_track USING gin (artist public.gin_trgm_ops)
    WHERE artist IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_music_article_album_title_trgm
    ON content.music_article USING gin (album_title public.gin_trgm_ops)
    WHERE album_title IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_music_article_album_artist_trgm
    ON content.music_article USING gin (album_artist public.gin_trgm_ops)
    WHERE album_artist IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_game_article_developer_trgm
    ON content.game_article USING gin (developer public.gin_trgm_ops)
    WHERE developer IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_game_article_engine_trgm
    ON content.game_article USING gin (engine public.gin_trgm_ops)
    WHERE engine IS NOT NULL;
