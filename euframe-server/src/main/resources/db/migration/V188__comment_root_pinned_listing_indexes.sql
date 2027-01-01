-- V188: 为作品主楼层评论列表部分索引补充 pinned DESC，恢复 LATEST 与 HOT 列表的有序索引扫描与 keyset 定位。
--
-- V180 为 interaction.comment 增加了 pinned 列及 uk_comment_pinned_root_per_article，
-- 并在 JdbcInteractionPersistenceAdapter.findRoots 中改为按 (pinned DESC, id DESC) 与
-- (pinned DESC, like_count DESC, id DESC) 排序及行值 keyset 翻页，但未同步更新 V155 创建的
-- idx_comment_root_latest 与 idx_comment_root_hot，导致查询无法利用有序索引扫描。

DROP INDEX IF EXISTS interaction.idx_comment_root_latest;
DROP INDEX IF EXISTS interaction.idx_comment_root_hot;

CREATE INDEX idx_comment_root_latest
    ON interaction.comment (article_id, pinned DESC, id DESC)
    WHERE parent_id IS NULL AND status = 'VISIBLE';

CREATE INDEX idx_comment_root_hot
    ON interaction.comment (article_id, pinned DESC, like_count DESC, id DESC)
    WHERE parent_id IS NULL AND status = 'VISIBLE';
