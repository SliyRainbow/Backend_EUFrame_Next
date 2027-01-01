-- V193: 为共现推荐查询（JdbcEngagementSignalAdapter.CO_ENGAGEMENTS_SQL）补充按作品与时间倒序的点赞部分索引。
--
-- raw_seed_engagers 通过 CROSS JOIN LATERAL 对每个种子作品分别采样最近 :maxSeedEngagers 条 LIKE 点赞与
-- VISIBLE 评论（ORDER BY created_at DESC, user_id DESC LIMIT :maxSeedEngagers）。
-- 评论分支复用现有 idx_comment_article_latest；点赞表此前仅有按 (article_id, user_id, reaction_type) 的
-- 唯一约束与按 (user_id, created_at DESC, id DESC) 的索引，缺少按作品时间倒序的索引，导致爆款作品需扫描并排序
-- 全量历史点赞。新增部分索引将点赞采样收敛为有界索引扫描。

CREATE INDEX IF NOT EXISTS idx_article_reaction_article_like_recent
    ON interaction.article_reaction (article_id, created_at DESC, user_id DESC)
    WHERE reaction_type = 'LIKE';
