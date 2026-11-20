CREATE TABLE content.article_view_daily (
    article_id BIGINT NOT NULL REFERENCES content.article(id) ON DELETE CASCADE,
    viewed_on DATE NOT NULL,
    view_count BIGINT NOT NULL CHECK (view_count >= 0),
    CONSTRAINT pk_article_view_daily PRIMARY KEY (viewed_on, article_id)
);

CREATE INDEX idx_article_view_daily_article ON content.article_view_daily (article_id, viewed_on);

COMMENT ON TABLE content.article_view_daily IS '每日有效浏览聚合，沿用作品、查看者、业务日期去重，不回填历史累计浏览。';
