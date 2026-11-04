-- 「看过这个的人还看了」按作品取最近的一批看客（JdbcViewHistoryAdapter.findCoViews）：
--   WHERE article_id = ? AND user_id <> ? ORDER BY last_viewed_at DESC, user_id DESC LIMIT n
-- 原来的 idx_view_history_article (article_id) 只能先取出这部作品的全部看客再排序，热门作品要读几万行；
-- 换成下面的三列索引后按索引顺序读够 n 行就停，三列都在索引里，可以只扫索引不回表。
-- 同一条语句里数候选作品的看客人数也走它。
--
-- 新索引仍以 article_id 开头，外键 fk_view_history_article 的级联删除与锁检查照样走它
-- （每个外键都要有以它开头的索引，DatabaseMigrationTest 守着这条），所以旧索引可以删掉，不必两份并存拖慢写入。
--
-- 锁与耗时：普通 CREATE INDEX 在构建期间阻塞 view_history 的写入（浏览上报）。当前规模毫秒级；
-- 大表上线前先量构建耗时，必要时改为单独的 CONCURRENTLY 迁移（不能放在事务里执行）。
CREATE INDEX idx_view_history_article_recent
    ON recommendation.view_history (article_id, last_viewed_at DESC, user_id DESC);

DROP INDEX recommendation.idx_view_history_article;
