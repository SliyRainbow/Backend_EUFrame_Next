-- V39: keep dynamic taxonomy edits correct under concurrent writes.

CREATE OR REPLACE FUNCTION content.enforce_taxonomy_selection_mode() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    mode varchar(16);
BEGIN
    -- A mode change takes an exclusive row lock on the dimension. Assignments
    -- share-lock that row, so a change cannot race with a new assignment.
    SELECT selection_mode INTO mode
    FROM content.taxonomy_dimension
    WHERE id = NEW.dimension_id
    FOR SHARE;

    -- Serialize assignments for the same article. Two concurrent inserts into
    -- a SINGLE dimension must not both observe an empty assignment list.
    PERFORM 1 FROM content.article WHERE id = NEW.article_id FOR UPDATE;

    IF mode = 'SINGLE' AND EXISTS (
        SELECT 1
        FROM content.article_taxonomy existing
        WHERE existing.article_id = NEW.article_id
          AND existing.dimension_id = NEW.dimension_id
          AND existing.term_id <> NEW.term_id
    ) THEN
        RAISE EXCEPTION 'taxonomy dimension % accepts only one term per article', NEW.dimension_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION content.enforce_taxonomy_dimension_mode_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.selection_mode = 'SINGLE' AND OLD.selection_mode <> 'SINGLE' AND EXISTS (
        SELECT 1 FROM content.article_taxonomy
        WHERE dimension_id = NEW.id
        GROUP BY article_id HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION 'taxonomy dimension % has articles with multiple terms', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_taxonomy_dimension_mode_change
    BEFORE UPDATE OF selection_mode ON content.taxonomy_dimension
    FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_dimension_mode_change();

CREATE FUNCTION content.enforce_taxonomy_term_hierarchy() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    -- Catalog edits in one dimension are infrequent. Serializing them prevents
    -- concurrent moves from creating a cycle which neither writer can see.
    PERFORM 1 FROM content.taxonomy_dimension WHERE id = NEW.dimension_id FOR UPDATE;
    IF NEW.parent_id IS NOT NULL AND EXISTS (
        WITH RECURSIVE ancestors AS (
            SELECT id, parent_id FROM content.taxonomy_term WHERE id = NEW.parent_id
            UNION
            SELECT parent.id, parent.parent_id
            FROM content.taxonomy_term parent
            JOIN ancestors child ON parent.id = child.parent_id
        )
        SELECT 1 FROM ancestors WHERE id = NEW.id
    ) THEN
        RAISE EXCEPTION 'taxonomy term hierarchy must not contain a cycle'
            USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.parent_id = NEW.id THEN
        RAISE EXCEPTION 'taxonomy term cannot be its own parent'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_taxonomy_term_hierarchy
    BEFORE INSERT OR UPDATE OF parent_id, dimension_id ON content.taxonomy_term
    FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_term_hierarchy();
