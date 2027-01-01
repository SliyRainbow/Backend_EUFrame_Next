-- V187: 论坛回复列表的覆盖部分索引与热门排序索引。
--
-- 1) idx_forum_reply_parent_published 覆盖已发布楼中楼的 (parent_reply_id, id) 顺序扫描与
--    author_id 拉黑过滤（INCLUDE），支撑 LATERAL 前 N 条预览、listChildrenPage 与 index-only countChildren；
--    保留 V13 的 idx_forum_reply_parent 以继续支撑外键与非 PUBLISHED 状态查询。
-- 2) idx_forum_reply_topic_hot 覆盖主楼按 (reaction_count DESC, id DESC) 排序与 keyset 翻页，
--    避免 HOT 模式执行额外 Sort。

CREATE INDEX IF NOT EXISTS idx_forum_reply_parent_published
    ON forum.reply (parent_reply_id, id)
    INCLUDE (author_id)
    WHERE parent_reply_id IS NOT NULL AND status = 'PUBLISHED';

CREATE INDEX IF NOT EXISTS idx_forum_reply_topic_hot
    ON forum.reply (topic_id, reaction_count DESC, id DESC)
    WHERE parent_reply_id IS NULL AND status = 'PUBLISHED';
