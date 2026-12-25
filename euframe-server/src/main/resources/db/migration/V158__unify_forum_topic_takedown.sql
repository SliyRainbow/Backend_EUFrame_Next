-- 将论坛主题帖历史静默「隐藏 (HIDDEN)」状态统一收敛为与作品管理一致的「下架退回 / 已驳回 (REJECTED)」：
-- 1. 保留历史已发布帖的 published_at 不变，使作者修订重提并获通过后不会异常刷新原始发布时序；
-- 2. 收紧 forum.topic 的 ck_forum_topic_status 约束，彻底消除作者端无法打开已隐藏帖（404）的业务闭环断层。

UPDATE forum.topic
SET status = 'REJECTED',
    updated_at = CURRENT_TIMESTAMP
WHERE status = 'HIDDEN';

ALTER TABLE forum.topic DROP CONSTRAINT ck_forum_topic_status;
ALTER TABLE forum.topic ADD CONSTRAINT ck_forum_topic_status
    CHECK (status IN ('DRAFT', 'PUBLISHED', 'PENDING', 'REJECTED', 'DELETED'));
