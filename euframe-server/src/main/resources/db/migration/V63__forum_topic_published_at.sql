-- 关注动态按「发布时间」给帖子排序：草稿隔一周才发、待审隔两天才过，都应该排在真正公开的那一刻，
-- 而不是创建的那一刻。created_at 回答不了这个问题，所以补 published_at。
--
-- 写入口径（JdbcForumTopicAdapter）：
--   * 直接发布的新帖：插入时记 CURRENT_TIMESTAMP；
--   * 其他状态迁到 PUBLISHED：COALESCE(published_at, CURRENT_TIMESTAMP)。只在第一次发布时记，
--     隐藏后恢复、删除后恢复都保留原时间，不会被当成新帖顶到粉丝动态的最前面。
--
-- 回填：已发布、已隐藏的帖子必然发布过，发布时间按 created_at 近似（老数据没有更准的来源）；
-- 已删除的分不清删之前有没有发布过，同样按发布过处理，管理员恢复时留在原来的位置。
-- 草稿、待审、驳回的帖子从没公开过，保持 NULL。
--
-- 锁与耗时：ADD COLUMN（可空、无默认值）只改元数据；但同一事务里的回填 UPDATE、CHECK 校验与建索引
-- 都在它拿到的 ACCESS EXCLUSIVE 锁下完成，锁持续到提交。forum.topic 在当前规模下是毫秒级；
-- 数十万行以上的库要先在等量数据上量一次耗时，再决定是否拆成分批回填 + NOT VALID 约束两步走。

ALTER TABLE forum.topic ADD COLUMN published_at timestamp with time zone;

UPDATE forum.topic
SET published_at = created_at
WHERE status IN ('PUBLISHED', 'HIDDEN', 'DELETED');

ALTER TABLE forum.topic
    ADD CONSTRAINT ck_forum_topic_published_at CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL);

-- 关注动态：author_id IN (关注的人) 按 (published_at, id) 倒序翻页，只覆盖已发布的帖子。
-- 现有的 idx_forum_topic_author 按 created_at 排、覆盖所有状态（我的帖子/个人主页用），答不了这个问题。
CREATE INDEX idx_forum_topic_author_published
    ON forum.topic (author_id, published_at DESC, id DESC)
    WHERE status = 'PUBLISHED';
