-- Channel-level Hero curation: editors choose which works appear in each content channel's Hero
-- showcase, in what order, and with what editorial recommendation copy.
-- Recommendation text remains stored in content.article.editor_recommendation (no duplicate column).

CREATE TABLE content.hero_pick_channel (
    article_type varchar(24) PRIMARY KEY,
    version bigint NOT NULL DEFAULT 0,
    updated_by bigint REFERENCES identity.user_account(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_hero_pick_channel_type CHECK (
        article_type IN ('VIDEO', 'MUSIC', 'LITERATURE', 'GALLERY', 'GAME')
    ),
    CONSTRAINT ck_hero_pick_channel_version CHECK (version >= 0)
);

CREATE INDEX idx_hero_pick_channel_editor ON content.hero_pick_channel(updated_by)
    WHERE updated_by IS NOT NULL;

COMMENT ON TABLE content.hero_pick_channel IS 'Per-channel optimistic lock and audit metadata for content Hero curation.';

INSERT INTO content.hero_pick_channel (article_type)
VALUES ('VIDEO'), ('MUSIC'), ('LITERATURE'), ('GALLERY'), ('GAME');

CREATE TABLE content.hero_pick (
    article_type varchar(24) NOT NULL REFERENCES content.hero_pick_channel(article_type),
    position smallint NOT NULL,
    article_id bigint NOT NULL,
    updated_by bigint REFERENCES identity.user_account(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (article_type, position),
    CONSTRAINT uk_hero_pick_article UNIQUE (article_id),
    CONSTRAINT fk_hero_pick_article_type FOREIGN KEY (article_id, article_type)
        REFERENCES content.article(id, article_type) ON DELETE CASCADE,
    CONSTRAINT ck_hero_pick_position CHECK (position BETWEEN 1 AND 12)
);

CREATE INDEX idx_hero_pick_editor ON content.hero_pick(updated_by)
    WHERE updated_by IS NOT NULL;

COMMENT ON TABLE content.hero_pick IS 'Editor-curated Hero works ordered per content channel; composite FK guarantees channel consistency.';

-- Migrate existing non-blank editor recommendations into ordered channel Hero picks (up to 12 per channel).
INSERT INTO content.hero_pick (article_type, position, article_id, updated_by, created_at, updated_at)
SELECT ranked.article_type,
       ranked.rn::smallint,
       ranked.id,
       ranked.editor_recommendation_by,
       COALESCE(ranked.editor_recommendation_at, CURRENT_TIMESTAMP),
       COALESCE(ranked.editor_recommendation_at, CURRENT_TIMESTAMP)
FROM (
    SELECT a.article_type,
           a.id,
           a.editor_recommendation_by,
           a.editor_recommendation_at,
           row_number() OVER (
               PARTITION BY a.article_type
               ORDER BY a.editor_recommendation_at DESC NULLS LAST,
                        a.published_at DESC NULLS LAST,
                        a.id DESC
           ) AS rn
    FROM content.article a
    WHERE a.deleted_at IS NULL
      AND a.editor_recommendation IS NOT NULL
      AND length(btrim(a.editor_recommendation)) > 0
) ranked
WHERE ranked.rn <= 12;

-- Clear orphaned recommendation copy beyond the per-channel cap or on soft-deleted works.
UPDATE content.article a
SET editor_recommendation = NULL
WHERE a.editor_recommendation IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM content.hero_pick hp WHERE hp.article_id = a.id
  );
