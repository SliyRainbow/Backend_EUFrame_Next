-- 回复按主评论与稳定 ID 分页，索引同时支撑预览与完整回复列表。
CREATE INDEX idx_comment_visible_parent_id
    ON interaction.comment(parent_id, id)
    WHERE status = 'VISIBLE' AND parent_id IS NOT NULL;

-- 清理由旧并发写入产生的孤立回复；保留原文和身份供审计，不删除历史记录。
WITH removed AS (
    UPDATE interaction.comment reply
    SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP,
        delete_reason = '所属主评论已删除，修复历史线程状态',
        updated_at = CURRENT_TIMESTAMP, version = reply.version + 1
    FROM interaction.comment root
    WHERE reply.parent_id = root.id AND root.status = 'DELETED' AND reply.status <> 'DELETED'
    RETURNING reply.article_id
)
UPDATE content.article_stat stat
SET comment_count = (
        SELECT count(*) FROM interaction.comment visible
        WHERE visible.article_id = stat.article_id AND visible.status = 'VISIBLE'
          AND (visible.parent_id IS NULL OR EXISTS (
              SELECT 1 FROM interaction.comment root
              WHERE root.id = visible.parent_id AND root.status = 'VISIBLE'))
    ), updated_at = CURRENT_TIMESTAMP
WHERE stat.article_id IN (SELECT article_id FROM removed);
