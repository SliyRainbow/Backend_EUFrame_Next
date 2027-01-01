-- V189: 为版块内帖子流（HOT / SCORE / NEWEST）补充按版块作用域划分的部分复合索引。
--
-- JdbcForumTopicAdapter.listStream 在指定 board_id 时按
-- (hot_score DESC, id DESC)、(score_total DESC, id DESC)、(created_at DESC, id DESC) 或
-- (last_reply_at DESC, id DESC) 排序并执行行值 keyset 翻页。
-- V13 仅为 last_reply_at 建立了版块级部分索引 idx_forum_topic_board_stream，
-- 其余三种排序此前仅有全站索引（idx_forum_topic_hot、idx_forum_topic_score_rank、
-- idx_forum_topic_admin_status_latest）。这里保留全部现有全站索引，新增版块级部分复合索引，
-- 仅以 WHERE status = 'PUBLISHED' 作为部分谓词，同时服务纯版块流与版块+话题流。

CREATE INDEX IF NOT EXISTS idx_forum_topic_board_hot
    ON forum.topic (board_id, hot_score DESC, id DESC)
    WHERE status = 'PUBLISHED';

CREATE INDEX IF NOT EXISTS idx_forum_topic_board_score
    ON forum.topic (board_id, score_total DESC, id DESC)
    WHERE status = 'PUBLISHED';

CREATE INDEX IF NOT EXISTS idx_forum_topic_board_newest
    ON forum.topic (board_id, created_at DESC, id DESC)
    WHERE status = 'PUBLISHED';
