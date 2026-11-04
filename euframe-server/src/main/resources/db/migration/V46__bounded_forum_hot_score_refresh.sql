-- One resumable refresh cursor; each worker locks this row for one bounded batch.
CREATE TABLE forum.hot_score_refresh (
    singleton smallint PRIMARY KEY CHECK (singleton = 1),
    cursor_id bigint NOT NULL DEFAULT 0 CHECK (cursor_id >= 0),
    peak numeric NOT NULL DEFAULT 10,
    score_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    next_run_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO forum.hot_score_refresh(singleton) VALUES (1);

-- Global normalization is read only at the beginning of a refresh cycle.
-- Cast before arithmetic so large counters cannot overflow bigint.
CREATE INDEX idx_topic_static_score ON forum.topic
    (((view_count::numeric + favorite_count::numeric * 10 + reply_count::numeric * 5 + score_total::numeric * 10)) DESC)
    WHERE status = 'PUBLISHED';
