-- V207: 为站内通知未读计数聚合与 SYSTEM/INTERACTIONS 分类游标分页补充覆盖索引与部分索引，
-- 消除 unreadCounts 的回表开销及分类分页的线性历史扫描，并移除已被覆盖索引替代的窄索引。

CREATE INDEX IF NOT EXISTS idx_message_notification_unread_covering
    ON message.notification (user_id) INCLUDE (type, actor_id)
    WHERE read_at IS NULL;

DROP INDEX IF EXISTS message.idx_message_notification_unread;

CREATE INDEX IF NOT EXISTS idx_message_notification_user_system
    ON message.notification (user_id, id DESC)
    WHERE actor_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_message_notification_user_interactions
    ON message.notification (user_id, id DESC)
    WHERE actor_id IS NOT NULL;
