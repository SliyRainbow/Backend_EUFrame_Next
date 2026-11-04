-- 首页个性化推荐的线上指标：每天按推荐理由（召回它的几路里说给他听的那一路，RecallChannel）数曝光与点击，
-- 看各路召回在真实流量里的点击率，给排序权重做线上校准——离线评估只能拿历史互动回放。
--
-- 只存按天、按理由聚合后的计数，不存谁看了什么：够算点击率，又不多留一份个人行为数据。
-- 曝光、点击都按人去重，窗口与排序的曝光降权相同（3 天内给同一人看过的同一部只算一次，去重记录在 Redis）；
-- 游客与关掉个性化的人看到的是热度排序，不计入。
--
-- 行数与流量无关（每天至多 6 行）；写入是每页一次按主键的 upsert。流量大到同一行的并发更新排队时，
-- 改为先在 Redis 里累加、定时落库。
CREATE TABLE recommendation.home_feed_daily_stat (
    stat_date   date        NOT NULL,
    reason      varchar(16) NOT NULL,
    impressions bigint      NOT NULL DEFAULT 0,
    clicks      bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_home_feed_daily_stat PRIMARY KEY (stat_date, reason),
    CONSTRAINT ck_home_feed_daily_stat_reason
        CHECK (reason IN ('FOLLOWING', 'INTEREST', 'SIMILAR', 'TITLE', 'TRENDING', 'FRESH')),
    CONSTRAINT ck_home_feed_daily_stat_counts CHECK (impressions >= 0 AND clicks >= 0)
);
COMMENT ON TABLE recommendation.home_feed_daily_stat IS
    '首页个性化推荐每天按推荐理由的曝光与点击（均按人去重）。stat_date 按业务时区。';
