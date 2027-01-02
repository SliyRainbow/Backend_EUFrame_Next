-- V206: 为论坛搜索及正文可见性判定中的 REPLY 门槛回帖校验补充部分复合索引，
-- 覆盖 WHERE topic_id = ? AND author_id = ? AND status = 'PUBLISHED' 探查。

CREATE INDEX IF NOT EXISTS idx_forum_reply_topic_author_published
    ON forum.reply (topic_id, author_id)
    WHERE status = 'PUBLISHED';
