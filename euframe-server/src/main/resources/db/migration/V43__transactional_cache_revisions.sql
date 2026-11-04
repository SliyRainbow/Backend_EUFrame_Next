-- Cache payloads may be stale, but a request may only use the namespace selected
-- by the authoritative database revision. Mutations and revision changes commit together.
CREATE TABLE system.cache_revision (
    cache_name varchar(40) PRIMARY KEY,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0)
);
INSERT INTO system.cache_revision(cache_name) VALUES ('content-article'), ('content-feed'), ('system-config');

CREATE FUNCTION system.advance_cache_revision() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE cache_key text;
BEGIN
    -- Fixed order for triggers that affect more than one namespace.
    FOREACH cache_key IN ARRAY TG_ARGV LOOP
        UPDATE system.cache_revision SET revision = revision + 1 WHERE cache_name = cache_key;
    END LOOP;
    RETURN NULL;
END;
$$;

-- Article statistics and view dedup are intentionally excluded: display counts
-- may be TTL-stale; authorization, status, text and media associations may not.
CREATE TRIGGER article_cache_revision
AFTER INSERT OR UPDATE OR DELETE ON content.article FOR EACH STATEMENT
EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');

DO $$
DECLARE table_name text;
BEGIN
    FOREACH table_name IN ARRAY ARRAY[
        'article_asset', 'article_media', 'article_tag', 'article_taxonomy',
        'gallery_article', 'gallery_image', 'game_article', 'game_package', 'literature_article',
        'media_asset', 'music_article', 'music_lyrics', 'music_track', 'tag',
        'taxonomy_dimension', 'taxonomy_term', 'video_article', 'video_episode', 'video_subtitle'
    ] LOOP
        EXECUTE format('CREATE TRIGGER content_cache_revision AFTER INSERT OR UPDATE OR DELETE ON content.%I '
            'FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision(''content-article'', ''content-feed'')', table_name);
    END LOOP;
END;
$$;

CREATE TRIGGER author_cache_revision
AFTER UPDATE OF username, nickname, avatar OR DELETE ON identity.user_account FOR EACH STATEMENT
EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');

CREATE TRIGGER storage_cache_revision
AFTER INSERT OR UPDATE OR DELETE ON system.storage_location FOR EACH STATEMENT
EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');

CREATE TRIGGER configuration_cache_revision
AFTER INSERT OR UPDATE OR DELETE ON system.configuration FOR EACH STATEMENT
EXECUTE FUNCTION system.advance_cache_revision('system-config');

COMMENT ON TABLE system.cache_revision IS 'Transactional cache namespaces. Read from primary DB; never cache this revision in Redis.';
