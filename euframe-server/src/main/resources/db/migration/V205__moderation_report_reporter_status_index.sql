-- V205: 为用户侧「我的举报」按举报人 + 状态倒序分页补充复合索引，
-- 同时移除已被复合前缀索引覆盖的冗余单列索引 idx_report_reporter。

CREATE INDEX IF NOT EXISTS idx_moderation_report_reporter_status_latest
    ON moderation.report (reporter_id, status, id DESC);

DROP INDEX IF EXISTS moderation.idx_report_reporter;
