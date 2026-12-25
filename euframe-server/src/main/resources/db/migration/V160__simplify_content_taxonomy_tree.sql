-- V160: collapse redundant content.taxonomy_dimension so content.taxonomy_term belongs
-- directly to one of the five fixed content domains (VIDEO, MUSIC, LITERATURE, GAME, GALLERY)
-- as a clean two-level category tree (top-level category -> optional child subcategory).

DROP TRIGGER IF EXISTS content_cache_revision ON content.taxonomy_dimension;
DROP TRIGGER IF EXISTS trg_article_taxonomy_selection_mode ON content.article_taxonomy;
DROP TRIGGER IF EXISTS trg_taxonomy_dimension_mode_change ON content.taxonomy_dimension;
DROP TRIGGER IF EXISTS trg_taxonomy_dimension_updated_at ON content.taxonomy_dimension;
DROP TRIGGER IF EXISTS trg_taxonomy_term_hierarchy ON content.taxonomy_term;

DROP FUNCTION IF EXISTS content.enforce_taxonomy_selection_mode();
DROP FUNCTION IF EXISTS content.enforce_taxonomy_dimension_mode_change();

ALTER TABLE content.taxonomy_term
    ADD COLUMN article_type varchar(16);

UPDATE content.taxonomy_term tm
SET article_type = td.article_type
FROM content.taxonomy_dimension td
WHERE td.id = tm.dimension_id;

-- Deduplicate any custom overlapping term_key across legacy dimensions within the same article_type.
WITH ranked AS (
    SELECT tm.id,
           tm.term_key,
           row_number() OVER (PARTITION BY tm.article_type, tm.term_key ORDER BY tm.dimension_id, tm.id) AS rn
    FROM content.taxonomy_term tm
)
UPDATE content.taxonomy_term tm
SET term_key = left(tm.term_key, 44) || '-' || tm.id
FROM ranked r
WHERE r.id = tm.id
  AND r.rn > 1;

-- Flatten any legacy >2-level term chain so every child points directly to a root category.
UPDATE content.taxonomy_term child
SET parent_id = parent.parent_id
FROM content.taxonomy_term parent
WHERE child.parent_id = parent.id
  AND parent.parent_id IS NOT NULL;

ALTER TABLE content.taxonomy_term
    ALTER COLUMN article_type SET NOT NULL,
    ADD CONSTRAINT ck_taxonomy_term_type CHECK (
        article_type IN ('VIDEO', 'MUSIC', 'LITERATURE', 'GAME', 'GALLERY')
    ),
    ADD CONSTRAINT uk_taxonomy_term_type_key UNIQUE (article_type, term_key),
    ADD CONSTRAINT uk_taxonomy_term_type_ref UNIQUE (id, article_type);

ALTER TABLE content.article_taxonomy
    DROP CONSTRAINT fk_article_taxonomy_term,
    DROP CONSTRAINT fk_article_taxonomy_dimension;

DROP INDEX IF EXISTS content.idx_article_taxonomy_dimension_type;
DROP INDEX IF EXISTS content.idx_article_taxonomy_term_dimension;
DROP INDEX IF EXISTS content.idx_article_taxonomy_article_dimension;

ALTER TABLE content.article_taxonomy
    DROP COLUMN dimension_id,
    ADD CONSTRAINT fk_article_taxonomy_term FOREIGN KEY (term_id, article_type)
        REFERENCES content.taxonomy_term (id, article_type) ON DELETE RESTRICT;

CREATE INDEX idx_article_taxonomy_article_order
    ON content.article_taxonomy (article_id, position, term_id);

ALTER TABLE content.taxonomy_term
    DROP CONSTRAINT fk_taxonomy_term_parent,
    DROP CONSTRAINT fk_taxonomy_term_dimension,
    DROP CONSTRAINT uk_taxonomy_term_dimension_ref,
    DROP CONSTRAINT uk_taxonomy_term_key;

DROP INDEX IF EXISTS content.idx_taxonomy_term_dimension_order;
DROP INDEX IF EXISTS content.idx_taxonomy_term_parent_dimension;

ALTER TABLE content.taxonomy_term
    DROP COLUMN dimension_id,
    ADD CONSTRAINT fk_taxonomy_term_parent FOREIGN KEY (parent_id, article_type)
        REFERENCES content.taxonomy_term (id, article_type) ON DELETE RESTRICT;

CREATE INDEX idx_taxonomy_term_type_order
    ON content.taxonomy_term (article_type, active, position, id);

CREATE INDEX idx_taxonomy_term_parent_type
    ON content.taxonomy_term (parent_id, article_type)
    WHERE parent_id IS NOT NULL;

DROP TABLE content.taxonomy_dimension;

CREATE OR REPLACE FUNCTION content.enforce_taxonomy_term_hierarchy() RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    target_parent_of_parent bigint;
BEGIN
    IF NEW.parent_id IS NULL THEN
        RETURN NEW;
    END IF;

    IF NEW.id IS NOT NULL AND NEW.parent_id = NEW.id THEN
        RAISE EXCEPTION 'taxonomy term cannot be its own parent'
            USING ERRCODE = '23514';
    END IF;

    SELECT parent_id
    INTO target_parent_of_parent
    FROM content.taxonomy_term
    WHERE id = NEW.parent_id
      AND article_type = NEW.article_type
    FOR SHARE;

    IF target_parent_of_parent IS NOT NULL THEN
        RAISE EXCEPTION 'taxonomy term hierarchy supports at most two levels under an article type'
            USING ERRCODE = '23514';
    END IF;

    IF TG_OP = 'UPDATE' AND NEW.id IS NOT NULL AND EXISTS (
        SELECT 1 FROM content.taxonomy_term child WHERE child.parent_id = NEW.id
    ) THEN
        RAISE EXCEPTION 'taxonomy term with child subcategories cannot be nested under another parent'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_taxonomy_term_hierarchy
    BEFORE INSERT OR UPDATE OF parent_id, article_type ON content.taxonomy_term
    FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_term_hierarchy();

COMMENT ON TABLE content.taxonomy_term IS
    'Two-level hierarchical work categories directly scoped to one fixed article_type (VIDEO, MUSIC, LITERATURE, GAME, GALLERY).';
COMMENT ON TABLE content.article_taxonomy IS
    'Article-to-category assignments. Composite foreign keys enforce that every assigned category belongs to the same article_type.';
