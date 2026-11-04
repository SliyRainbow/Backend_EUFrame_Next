-- 封禁账号的作品对别人一律不可见：content 的可见谓词（ContentVisibilitySql.AUTHOR_ACTIVE）
-- 用「不存在不正常的作者」做反连接。不正常的账号只是极少数，这个部分索引只收这些行，
-- 反连接查的是一个很小的集合，不随全站账号数增长。
CREATE INDEX idx_user_account_inactive ON identity.user_account (id) WHERE status <> 1;

-- 封禁、解封改变作品的可见性：与改昵称、头像一样，同事务推进作品详情与列表的缓存版本，
-- 不等缓存过期（V43 的触发器原先不看 status）。
DROP TRIGGER author_cache_revision ON identity.user_account;
CREATE TRIGGER author_cache_revision
AFTER UPDATE OF username, nickname, avatar, status OR DELETE ON identity.user_account FOR EACH STATEMENT
EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');
