-- Materialized visibility-tiered subject discovery summary for GET /api/v1/forum/subjects.
-- Precomputes per-tier (PUBLIC / SIGNIN / VIP) post counts, hot score sums, and latest reply
-- timestamps so subject discovery and keyword search read forum.tag + forum.subject_discovery_summary
-- without scanning forum.topic or forum.topic_tag on every request.
CREATE TABLE forum.subject_discovery_summary (
    tag_id          bigint NOT NULL REFERENCES forum.tag (id) ON DELETE CASCADE,
    visibility_tier character varying(16) NOT NULL,
    post_count      bigint NOT NULL DEFAULT 0,
    hot_score_sum   bigint NOT NULL DEFAULT 0,
    last_reply_at   timestamp with time zone,
    updated_at      timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (visibility_tier, tag_id),
    CONSTRAINT ck_forum_subject_discovery_summary_tier
        CHECK (visibility_tier IN ('PUBLIC', 'SIGNIN', 'VIP')),
    CONSTRAINT ck_forum_subject_discovery_summary_post_count
        CHECK (post_count >= 0),
    CONSTRAINT ck_forum_subject_discovery_summary_hot_score_sum
        CHECK (hot_score_sum >= 0)
);

CREATE INDEX idx_forum_subject_discovery_summary_tag
    ON forum.subject_discovery_summary (tag_id);

CREATE INDEX idx_forum_subject_discovery_summary_rank
    ON forum.subject_discovery_summary (
        visibility_tier,
        hot_score_sum DESC,
        post_count DESC,
        last_reply_at DESC NULLS LAST,
        tag_id DESC
    );

COMMENT ON TABLE forum.subject_discovery_summary IS
    '物化的论坛话题发现汇总表：按 PUBLIC/SIGNIN/VIP 可见层级预聚合有效帖数、热度总和与最近回复时间，由定时任务刷新，避免发现页与检索每次扫描 forum.topic。';

-- Backfill existing TOPIC tags matching AccountStandingSql.inGoodStanding("t.author_id")
-- and ForumStreamVisibilitySql.BOARD_ACCESS across all three visibility tiers.
INSERT INTO forum.subject_discovery_summary (
    tag_id, visibility_tier, post_count, hot_score_sum, last_reply_at, updated_at
)
SELECT tt.tag_id,
       tiers.visibility_tier,
       count(t.id) AS post_count,
       COALESCE(sum(GREATEST(t.hot_score, 0)), 0) AS hot_score_sum,
       max(t.last_reply_at) AS last_reply_at,
       CURRENT_TIMESTAMP
FROM forum.tag g
JOIN forum.topic_tag tt ON tt.tag_id = g.id
JOIN forum.topic t ON t.id = tt.topic_id
    AND t.status = 'PUBLISHED'
    AND NOT EXISTS (
        SELECT 1 FROM identity.user_account banned_account
        WHERE banned_account.id = t.author_id
          AND banned_account.status NOT IN (1, 2)
    )
JOIN forum.board b ON b.id = t.board_id
    AND b.status = 'ACTIVE'
JOIN (
    VALUES
        ('PUBLIC', 'PUBLIC'),
        ('SIGNIN', 'PUBLIC'),
        ('SIGNIN', 'SIGNIN'),
        ('VIP', 'PUBLIC'),
        ('VIP', 'SIGNIN'),
        ('VIP', 'VIP')
) AS tiers(visibility_tier, board_access)
    ON tiers.board_access = b.view_access
WHERE g.kind = 'TOPIC'
GROUP BY tt.tag_id, tiers.visibility_tier
ON CONFLICT (visibility_tier, tag_id) DO NOTHING;
