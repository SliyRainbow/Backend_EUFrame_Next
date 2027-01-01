-- V204: 为公开用户目录无关键词浏览（status = 1 按 id 降序分页与计数）补充部分索引，
-- 避免 UserRepository.findByStatusOrderByIdDesc 退化为全表扫描与排序。

CREATE INDEX IF NOT EXISTS idx_user_account_active_id
    ON identity.user_account (id DESC)
    WHERE status = 1;
