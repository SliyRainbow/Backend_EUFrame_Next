-- 支撑管理后台「评论管理 -> 帖子评论」跨帖按状态与时间倒序全局巡检分页
CREATE INDEX IF NOT EXISTS idx_forum_reply_admin_status_latest
    ON forum.reply USING btree (status, created_at DESC, id DESC);
