-- 标题相近的作品（多半是同一系列：续集、新一话、同名作品的更新）：推荐召回与详情页相关推荐都用它。
-- 按字符三元组（pg_trgm）比，中文逐字切分同样适用。

-- 比之前先去掉老站标题里的方括号标注（【25.12.31/熟/双端/视觉小说】【胆小勿入】这类日期、平台、分组），
-- 否则两部毫不相干的游戏只因标注相同就显得相近。推荐理由里提到作品时也用它（一句话里放不下整串标注）。
-- IMMUTABLE：它要做索引表达式。
CREATE FUNCTION content.bare_title(title text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
AS $$
    SELECT btrim(regexp_replace(title, '【[^】]*】', ' ', 'g'))
$$;

-- 近邻查询（ORDER BY 标题键 <-> 种子的标题键 LIMIT n）要 GiST。只收公开作品：
-- 谓词与 ContentVisibilitySql.PUBLIC 的前三项一致，查询里的可见条件能推出它。
CREATE INDEX idx_article_title_similarity ON content.article
    USING gist (content.bare_title(title) public.gist_trgm_ops)
    WHERE status = 'PUBLISHED' AND visibility = 'PUBLIC' AND deleted_at IS NULL;
