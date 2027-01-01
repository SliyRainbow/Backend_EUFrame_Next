-- V185: 私信会话历史规范化参与者对索引。
--
-- message.chat_message 原先仅建有单向参与者索引（sender_id, receiver_id, id DESC 与
-- receiver_id, sender_id, id DESC），查询双向会话历史时 PostgreSQL 必须合并两条索引扫描
-- 并对全量会话消息排序。
-- 新增规范化参与者对联合索引 (LEAST(sender_id, receiver_id), GREATEST(sender_id, receiver_id), id DESC)，
-- 使首屏与 beforeId 游标切片查询都能通过单次有序索引扫描完成。
-- 保留原有单向索引与未读局部索引，避免影响其他单向查询路径。

CREATE INDEX IF NOT EXISTS idx_chat_message_conversation_history
    ON message.chat_message (LEAST(sender_id, receiver_id), GREATEST(sender_id, receiver_id), id DESC);
