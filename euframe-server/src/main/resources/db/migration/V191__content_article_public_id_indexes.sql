-- V191: 为推荐发现通道（JdbcContentRecommendationReader.discover）补充按公开可见作品 id 排序的部分索引。
--
-- discover 通过 MIN(id)/MAX(id) 探测与按种子生成的分段枢轴（a.id >= pivot_id ORDER BY a.id ASC LIMIT :perPivotLimit）
-- 做有界采样，再仅对采样集合计算 hashtextextended 排序，避免全库扫描排序。
-- 部分谓词与 ContentVisibilitySql.PUBLIC 前三项（以及 idx_article_public_latest / idx_article_type_public_latest）一致。

CREATE INDEX IF NOT EXISTS idx_article_public_id
    ON content.article (id)
    WHERE status = 'PUBLISHED' AND visibility = 'PUBLIC' AND deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_article_type_public_id
    ON content.article (article_type, id)
    WHERE status = 'PUBLISHED' AND visibility = 'PUBLIC' AND deleted_at IS NULL;
