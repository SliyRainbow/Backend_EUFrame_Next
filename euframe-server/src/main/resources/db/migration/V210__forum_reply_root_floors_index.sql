-- V210: 为论坛主楼分页（JdbcForumReplyAdapter.listFloors 的 OLDEST / NEWEST 排序与游标翻页）补充部分复合索引，
-- 仅索引已发布主楼 (parent_reply_id IS NULL AND status = 'PUBLISHED')，
-- 支持按 (topic_id, id) 正向（OLDEST）与反向（NEWEST）有序扫描，避免回表过滤楼中楼及非已发布回复。

CREATE INDEX IF NOT EXISTS idx_forum_reply_topic_root_id
    ON forum.reply (topic_id, id)
    WHERE parent_reply_id IS NULL AND status = 'PUBLISHED';
