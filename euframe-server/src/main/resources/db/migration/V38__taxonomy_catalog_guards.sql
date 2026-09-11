-- V38: database guards for mutable taxonomy metadata.

CREATE FUNCTION content.touch_taxonomy_updated_at() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_taxonomy_dimension_updated_at
    BEFORE UPDATE ON content.taxonomy_dimension
    FOR EACH ROW EXECUTE FUNCTION content.touch_taxonomy_updated_at();

CREATE TRIGGER trg_taxonomy_term_updated_at
    BEFORE UPDATE ON content.taxonomy_term
    FOR EACH ROW EXECUTE FUNCTION content.touch_taxonomy_updated_at();

CREATE FUNCTION content.enforce_taxonomy_selection_mode() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    mode varchar(16);
BEGIN
    SELECT selection_mode INTO mode
    FROM content.taxonomy_dimension
    WHERE id = NEW.dimension_id;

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

CREATE TRIGGER trg_article_taxonomy_selection_mode
    BEFORE INSERT OR UPDATE OF article_id, dimension_id, term_id
    ON content.article_taxonomy
    FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_selection_mode();
