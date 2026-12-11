-- 官方用户文档已在 V115 独立拆入 content.document，并通过 content.document_route 承接永久重定向。
-- 早期离线迁移仅将原 content.article 中的对应记录置为 ARCHIVED + PRIVATE 而未标记软删除，
-- 导致原挂名作者在创作中心及管理员在后台作品列表中仍会看到已拆出的旧版文档记录。
-- 此处按幂等条件补齐 deleted_at，既完整保留历史主键与关联外键约束，又使其彻底退出作品管理视图。
UPDATE content.article a
SET deleted_at = CURRENT_TIMESTAMP,
    updated_at = CURRENT_TIMESTAMP
WHERE a.deleted_at IS NULL
  AND a.article_type = 'LITERATURE'
  AND a.status = 'ARCHIVED'
  AND a.visibility = 'PRIVATE'
  AND EXISTS (
      SELECT 1
      FROM content.document_route r
      WHERE r.path = '/literature/' || a.id::text
  );
