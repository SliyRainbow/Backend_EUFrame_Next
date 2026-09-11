-- V40: give content.article_stat.view_count a write path.
--
-- feed POPULAR sort and search hot ranking read article_stat.view_count, but no
-- code path ever incremented it. Mirror the forum.topic_view_dedup pattern
-- (V18): dedupe marks are volatile, one row per (article, viewer, day), purged
-- by a scheduled job that keeps only the last two days.

CREATE TABLE content.article_view_dedup (
    article_id bigint NOT NULL,
    viewer_key character varying(64) NOT NULL,
    viewed_on date NOT NULL,
    CONSTRAINT article_view_dedup_pkey PRIMARY KEY (article_id, viewer_key, viewed_on),
    CONSTRAINT fk_article_view_dedup_article FOREIGN KEY (article_id)
        REFERENCES content.article (id) ON DELETE CASCADE
);

CREATE INDEX idx_content_article_view_dedup_day ON content.article_view_dedup (viewed_on);

COMMENT ON TABLE content.article_view_dedup IS '文章浏览去重（按天）。定时清理，仅保留近两天。';
