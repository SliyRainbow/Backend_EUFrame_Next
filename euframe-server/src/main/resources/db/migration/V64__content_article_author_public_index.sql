-- 关注动态的作品一侧：author_id IN (关注的人) 按 (published_at, id) 倒序翻页。
-- 现有的 idx_article_author_latest 按 created_at 排、覆盖所有状态（作者管理自己的作品用），
-- 回答不了「这些作者最新公开发布的是哪几篇」。部分索引谓词与公开 feed 的 WHERE 保持一致，
-- 私密、未发布、已删除的文章不进索引。
--
-- 锁与耗时：普通 CREATE INDEX 在构建期间阻塞 content.article 的写入。当前规模毫秒级；
-- 大表上线前先量构建耗时，必要时改为单独的 CONCURRENTLY 迁移（不能放在事务里执行）。
CREATE INDEX idx_article_author_public_published
    ON content.article (author_id, published_at DESC, id DESC)
    WHERE status = 'PUBLISHED' AND visibility = 'PUBLIC' AND deleted_at IS NULL;
