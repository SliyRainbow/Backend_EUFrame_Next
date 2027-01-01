-- V192: 为论坛受限阅读门槛的已发布帖子补充部分索引，消除已登录搜索前置探测的全表扫描。
--
-- JdbcForumSearchIndexLoader.hasPrivilegedOrRestrictedBodyMatch 在调用 Meilisearch 前会探测
-- 当前已登录查看者是否命中外部公开索引未收录的受限正文帖子（status = 'PUBLISHED' AND view_access <> 'PUBLIC'）。
-- 该谓词与下方部分索引完全匹配，仅覆盖少量受限帖子，避免全站公开帖线性扫描。

CREATE INDEX IF NOT EXISTS idx_forum_topic_published_restricted
    ON forum.topic (id)
    WHERE status = 'PUBLISHED' AND view_access <> 'PUBLIC';
