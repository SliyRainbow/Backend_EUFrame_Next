ALTER TABLE recommendation.home_feed_daily_stat
    DROP CONSTRAINT ck_home_feed_daily_stat_reason;

ALTER TABLE recommendation.home_feed_daily_stat
    ADD CONSTRAINT ck_home_feed_daily_stat_reason
        CHECK (reason IN ('FOLLOWING', 'INTEREST', 'SIMILAR', 'TITLE', 'TRENDING', 'FRESH', 'DISCOVERY'));

ALTER TABLE recommendation.home_feed_daily_stat
    ADD COLUMN scope_type VARCHAR(16) NOT NULL DEFAULT 'LEGACY',
    ADD CONSTRAINT ck_home_feed_daily_stat_scope CHECK (scope_type IN ('LEGACY', 'HOME', 'VIDEO', 'MUSIC', 'GALLERY', 'LITERATURE', 'GAME'));

ALTER TABLE recommendation.home_feed_daily_stat DROP CONSTRAINT pk_home_feed_daily_stat;
ALTER TABLE recommendation.home_feed_daily_stat ADD CONSTRAINT pk_home_feed_daily_stat PRIMARY KEY (stat_date, scope_type, reason);

COMMENT ON COLUMN recommendation.home_feed_daily_stat.scope_type IS
    '推荐展示范围；LEGACY 为旧版按接口返回计数的数据，HOME 及各作品类型为实际可见曝光。';
