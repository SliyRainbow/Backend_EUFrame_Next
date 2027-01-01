-- V193: 为文章点赞补充按文章倒序采样的部分索引，配合 CO_ENGAGEMENTS_SQL 的 LATERAL LIMIT 避免扫描爆款文章全量历史点赞。
--
-- JdbcEngagementSignalAdapter.CO_ENGAGEMENTS_SQL 在 raw_seed_engagers 中对每个种子作品按
-- (created_at DESC, user_id DESC) 采样最近 :maxSeedEngagers 位点赞用户（reaction_type = 'LIKE'）。
-- 该部分索引与谓词和排序键完全匹配，使点赞分支可按单种子有界索引扫描并提前 LIMIT 终止。

CREATE INDEX IF NOT EXISTS idx_article_reaction_article_like_recent
    ON interaction.article_reaction (article_id, created_at DESC, user_id DESC)
    WHERE reaction_type = 'LIKE';
