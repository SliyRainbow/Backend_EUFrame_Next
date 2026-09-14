--
-- EUFrame 集成测试用的 schema 快照（仅结构，无数据）。
--
-- 由本地 dev 库 pg_dump --schema-only --no-owner --no-privileges 生成，与 db/migration 的
-- Flyway 版本保持同步。**加了迁移就要重新生成这个文件**，否则 JDBC 集成测试会报
-- relation/column does not exist。重新生成请用 euframe-testkit/regen-schema.mjs。
--

--
-- PostgreSQL database dump
--


-- Dumped from database version 17.11 (Debian 17.11-1.pgdg13+2)
-- Dumped by pg_dump version 17.11 (Debian 17.11-1.pgdg13+2)

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: collection; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA collection;


--
-- Name: content; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA content;


--
-- Name: forum; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA forum;


--
-- Name: growth; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA growth;


--
-- Name: identity; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA identity;


--
-- Name: interaction; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA interaction;


--
-- Name: ledger; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA ledger;


--
-- Name: message; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA message;


--
-- Name: moderation; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA moderation;


--
-- Name: system; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA system;


--
-- Name: pg_stat_statements; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pg_stat_statements WITH SCHEMA public;


--
-- Name: EXTENSION pg_stat_statements; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION pg_stat_statements IS 'track planning and execution statistics of all SQL statements executed';


--
-- Name: pg_trgm; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;


--
-- Name: EXTENSION pg_trgm; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION pg_trgm IS 'text similarity measurement and index searching based on trigrams';


--
-- Name: enforce_article_extension_type(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.enforce_article_extension_type() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    actual_type VARCHAR(24);
BEGIN
    SELECT article_type INTO actual_type
    FROM content.article
    WHERE id = NEW.article_id;

    IF actual_type IS DISTINCT FROM TG_ARGV[0] THEN
        RAISE EXCEPTION 'article % has type %, expected %', NEW.article_id, actual_type, TG_ARGV[0]
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: enforce_taxonomy_dimension_mode_change(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.enforce_taxonomy_dimension_mode_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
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


--
-- Name: enforce_taxonomy_selection_mode(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.enforce_taxonomy_selection_mode() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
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


--
-- Name: enforce_taxonomy_term_hierarchy(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.enforce_taxonomy_term_hierarchy() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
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


--
-- Name: sync_media_article_asset(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_article_asset() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'ARTICLE_ASSET' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.asset_id, NEW.asset_role, 'ARTICLE_ASSET', NEW.id,
            NEW.position, NEW.caption
        );
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_article_cover(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_article_cover() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    DELETE FROM content.article_media
    WHERE source_kind = 'ARTICLE_COVER' AND article_id = NEW.id;

    IF NEW.cover_asset_id IS NOT NULL THEN
        INSERT INTO content.article_media (article_id, asset_id, role, source_kind, source_id)
        VALUES (NEW.id, NEW.cover_asset_id, 'COVER', 'ARTICLE_COVER', 0);
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_gallery_image(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_gallery_image() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'GALLERY_IMAGE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.image_asset_id, 'GALLERY_IMAGE', 'GALLERY_IMAGE', NEW.id,
            NEW.position, NEW.title
        );
        IF NEW.thumbnail_asset_id IS NOT NULL THEN
            INSERT INTO content.article_media (
                article_id, asset_id, role, source_kind, source_id, position, caption
            ) VALUES (
                NEW.article_id, NEW.thumbnail_asset_id, 'GALLERY_THUMBNAIL', 'GALLERY_IMAGE', NEW.id,
                NEW.position, NEW.title
            );
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_game_package(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_game_package() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'GAME_PACKAGE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.asset_id, 'GAME_PACKAGE', 'GAME_PACKAGE', NEW.id,
            NEW.position, NEW.platform
        );
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_music_lyrics(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_music_lyrics() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    owning_article bigint;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'MUSIC_LYRICS' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.source_asset_id IS NOT NULL THEN
        SELECT t.article_id INTO owning_article
        FROM content.music_track t WHERE t.id = NEW.track_id;
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, caption
        ) VALUES (
            owning_article, NEW.source_asset_id, 'LYRICS', 'MUSIC_LYRICS', NEW.id,
            NEW.language_tag
        );
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_music_track(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_music_track() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'MUSIC_TRACK' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.audio_asset_id, 'AUDIO', 'MUSIC_TRACK', NEW.id,
            NEW.position, NEW.title
        );
        IF NEW.cover_asset_id IS NOT NULL THEN
            INSERT INTO content.article_media (
                article_id, asset_id, role, source_kind, source_id, position, caption
            ) VALUES (
                NEW.article_id, NEW.cover_asset_id, 'TRACK_COVER', 'MUSIC_TRACK', NEW.id,
                NEW.position, NEW.title
            );
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_video_episode(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_video_episode() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'VIDEO_EPISODE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.video_asset_id, 'VIDEO', 'VIDEO_EPISODE', NEW.id,
            NEW.position, NEW.title
        );
        IF NEW.poster_asset_id IS NOT NULL THEN
            INSERT INTO content.article_media (
                article_id, asset_id, role, source_kind, source_id, position, caption
            ) VALUES (
                NEW.article_id, NEW.poster_asset_id, 'POSTER', 'VIDEO_EPISODE', NEW.id,
                NEW.position, NEW.title
            );
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_media_video_subtitle(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_video_subtitle() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    owning_article bigint;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'VIDEO_SUBTITLE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        SELECT e.article_id INTO owning_article
        FROM content.video_episode e WHERE e.id = NEW.episode_id;
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            owning_article, NEW.asset_id, 'SUBTITLE', 'VIDEO_SUBTITLE', NEW.id,
            NEW.position, NEW.label
        );
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: touch_taxonomy_updated_at(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.touch_taxonomy_updated_at() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: collection_article; Type: TABLE; Schema: collection; Owner: -
--

CREATE TABLE collection.collection_article (
    collection_id bigint NOT NULL,
    article_id bigint NOT NULL,
    added_by bigint NOT NULL,
    note character varying(500),
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_collection_article_position CHECK (("position" >= 0))
);


--
-- Name: user_collection; Type: TABLE; Schema: collection; Owner: -
--

CREATE TABLE collection.user_collection (
    id bigint NOT NULL,
    owner_id bigint NOT NULL,
    name character varying(100) NOT NULL,
    description character varying(500),
    visibility character varying(16) DEFAULT 'PRIVATE'::character varying NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_user_collection_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_user_collection_visibility CHECK (((visibility)::text = ANY (ARRAY[('PUBLIC'::character varying)::text, ('UNLISTED'::character varying)::text, ('PRIVATE'::character varying)::text])))
);


--
-- Name: user_collection_id_seq; Type: SEQUENCE; Schema: collection; Owner: -
--

ALTER TABLE collection.user_collection ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME collection.user_collection_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article (
    id bigint NOT NULL,
    author_id bigint NOT NULL,
    article_type character varying(24) NOT NULL,
    status character varying(24) DEFAULT 'DRAFT'::character varying NOT NULL,
    visibility character varying(24) DEFAULT 'PUBLIC'::character varying NOT NULL,
    slug character varying(200),
    title character varying(200) NOT NULL,
    summary character varying(500),
    body_html text DEFAULT ''::text NOT NULL,
    cover_asset_id bigint,
    content_rating character varying(16) DEFAULT 'GENERAL'::character varying NOT NULL,
    published_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    deleted_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    reviewed_by bigint,
    reviewed_at timestamp with time zone,
    rejection_reason character varying(500),
    search_vector tsvector GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, (((((COALESCE(title, ''::character varying))::text || ' '::text) || (COALESCE(summary, ''::character varying))::text) || ' '::text) || COALESCE(body_html, ''::text)))) STORED,
    CONSTRAINT ck_article_publish_time CHECK ((((status)::text <> 'PUBLISHED'::text) OR (published_at IS NOT NULL))),
    CONSTRAINT ck_article_rating CHECK (((content_rating)::text = ANY (ARRAY[('GENERAL'::character varying)::text, ('TEEN'::character varying)::text, ('MATURE'::character varying)::text, ('ADULT'::character varying)::text]))),
    CONSTRAINT ck_article_status CHECK (((status)::text = ANY (ARRAY[('DRAFT'::character varying)::text, ('IN_REVIEW'::character varying)::text, ('PUBLISHED'::character varying)::text, ('REJECTED'::character varying)::text, ('ARCHIVED'::character varying)::text]))),
    CONSTRAINT ck_article_title CHECK ((length(btrim((title)::text)) > 0)),
    CONSTRAINT ck_article_type CHECK (((article_type)::text = ANY (ARRAY[('VIDEO'::character varying)::text, ('MUSIC'::character varying)::text, ('LITERATURE'::character varying)::text, ('GALLERY'::character varying)::text, ('GAME'::character varying)::text]))),
    CONSTRAINT ck_article_visibility CHECK (((visibility)::text = ANY (ARRAY[('PUBLIC'::character varying)::text, ('MEMBERS_ONLY'::character varying)::text, ('PRIVATE'::character varying)::text, ('UNLISTED'::character varying)::text])))
);


--
-- Name: article_asset; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_asset (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    asset_role character varying(24) NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    caption character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_asset_position CHECK (("position" >= 0)),
    CONSTRAINT ck_article_asset_role CHECK (((asset_role)::text = ANY ((ARRAY['ATTACHMENT'::character varying, 'PROMOTION'::character varying, 'SOURCE'::character varying, 'DOWNLOAD'::character varying])::text[])))
);


--
-- Name: TABLE article_asset; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_asset IS '文章的附加文件（额外下载、源文件、宣传图）。封面不在这里——那是 article.cover_asset_id。注意：其中约 726 行 ATTACHMENT 与 845 行 SOURCE 的 (article_id, asset_id) 同时出现在类型化子表里（迁移时双写所致）。是否去重需要业务判断，V34 没有动它们，因为「同一文件既是分集视频又作为附件提供下载」也可能是有意的。';


--
-- Name: article_asset_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.article_asset ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.article_asset_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: article_command; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_command (
    request_id uuid NOT NULL,
    actor_id bigint NOT NULL,
    operation character varying(24) NOT NULL,
    request_sha256 character(64) NOT NULL,
    article_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    completed_at timestamp with time zone,
    CONSTRAINT ck_article_command_completion CHECK ((((article_id IS NULL) AND (completed_at IS NULL)) OR ((article_id IS NOT NULL) AND (completed_at IS NOT NULL)))),
    CONSTRAINT ck_article_command_operation CHECK (((operation)::text = 'CREATE'::text)),
    CONSTRAINT ck_article_command_sha256 CHECK ((request_sha256 ~ '^[0-9a-f]{64}$'::text))
);


--
-- Name: article_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.article ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.article_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: article_media; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_media (
    article_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    role character varying(24) NOT NULL,
    source_kind character varying(24) NOT NULL,
    source_id bigint DEFAULT 0 NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    caption character varying(500),
    CONSTRAINT ck_article_media_position CHECK (("position" >= 0)),
    CONSTRAINT ck_article_media_role CHECK (((role)::text = ANY ((ARRAY['COVER'::character varying, 'ATTACHMENT'::character varying, 'SOURCE'::character varying, 'DOWNLOAD'::character varying, 'PROMOTION'::character varying, 'VIDEO'::character varying, 'POSTER'::character varying, 'SUBTITLE'::character varying, 'AUDIO'::character varying, 'TRACK_COVER'::character varying, 'LYRICS'::character varying, 'GALLERY_IMAGE'::character varying, 'GALLERY_THUMBNAIL'::character varying, 'GAME_PACKAGE'::character varying])::text[]))),
    CONSTRAINT ck_article_media_source_id CHECK ((source_id >= 0)),
    CONSTRAINT ck_article_media_source_kind CHECK (((source_kind)::text = ANY ((ARRAY['ARTICLE_COVER'::character varying, 'ARTICLE_ASSET'::character varying, 'VIDEO_EPISODE'::character varying, 'VIDEO_SUBTITLE'::character varying, 'MUSIC_TRACK'::character varying, 'MUSIC_LYRICS'::character varying, 'GALLERY_IMAGE'::character varying, 'GAME_PACKAGE'::character varying])::text[])))
);


--
-- Name: TABLE article_media; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_media IS '资产引用注册表：「哪个媒体被哪篇文章以什么角色引用」的唯一权威入口。由各来源表上的 content.sync_media_* 触发器自动维护，**不要**在应用代码里直接写本表。新增内容类型时必须同时加一个 sync_media_* 触发器，否则该类型的媒体会被鉴权判为不可访问。';


--
-- Name: COLUMN article_media.source_kind; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.article_media.source_kind IS '来源表标识。与 role 一起唯一确定"资产存在哪张表的哪一列"，供 replaceReviewAsset 定向更新。';


--
-- Name: COLUMN article_media.source_id; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.article_media.source_id IS '来源行主键；0 表示来源不是子表行（article.cover_asset_id）。';


--
-- Name: article_review_event; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_review_event (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    reviewer_id bigint NOT NULL,
    action character varying(16) NOT NULL,
    from_status character varying(24) NOT NULL,
    to_status character varying(24) NOT NULL,
    reason_code character varying(64),
    reason character varying(500),
    internal_note character varying(1000),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_review_event_action CHECK (((action)::text = ANY (ARRAY[('APPROVE'::character varying)::text, ('REJECT'::character varying)::text])))
);


--
-- Name: article_review_event_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.article_review_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.article_review_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: article_stat; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_stat (
    article_id bigint NOT NULL,
    view_count bigint DEFAULT 0 NOT NULL,
    like_count bigint DEFAULT 0 NOT NULL,
    comment_count bigint DEFAULT 0 NOT NULL,
    favorite_count bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_stat_nonnegative CHECK (((view_count >= 0) AND (like_count >= 0) AND (comment_count >= 0) AND (favorite_count >= 0)))
);


--
-- Name: article_tag; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_tag (
    article_id bigint NOT NULL,
    tag_id bigint NOT NULL,
    "position" smallint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_article_tag_position CHECK (("position" >= 0))
);


--
-- Name: article_taxonomy; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_taxonomy (
    article_id bigint NOT NULL,
    article_type character varying(16) NOT NULL,
    dimension_id bigint NOT NULL,
    term_id bigint NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_taxonomy_position CHECK (("position" >= 0)),
    CONSTRAINT ck_article_taxonomy_type CHECK (((article_type)::text = ANY ((ARRAY['VIDEO'::character varying, 'MUSIC'::character varying, 'LITERATURE'::character varying, 'GAME'::character varying, 'GALLERY'::character varying])::text[])))
);


--
-- Name: TABLE article_taxonomy; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_taxonomy IS 'Article-to-term assignments. Composite foreign keys enforce that a term belongs to the article type.';


--
-- Name: article_view_dedup; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_view_dedup (
    article_id bigint NOT NULL,
    viewer_key character varying(64) NOT NULL,
    viewed_on date NOT NULL
);


--
-- Name: TABLE article_view_dedup; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_view_dedup IS '文章浏览去重（按天）。定时清理，仅保留近两天。';


--
-- Name: gallery_article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.gallery_article (
    article_id bigint NOT NULL,
    layout_style character varying(16) DEFAULT 'MASONRY'::character varying NOT NULL,
    CONSTRAINT ck_gallery_layout CHECK (((layout_style)::text = ANY (ARRAY[('MASONRY'::character varying)::text, ('GRID'::character varying)::text, ('SLIDESHOW'::character varying)::text])))
);


--
-- Name: gallery_image; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.gallery_image (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    image_asset_id bigint NOT NULL,
    thumbnail_asset_id bigint,
    "position" integer NOT NULL,
    title character varying(200),
    caption character varying(1000),
    alt_text character varying(300),
    CONSTRAINT ck_gallery_image_position CHECK (("position" >= 0))
);


--
-- Name: gallery_image_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.gallery_image ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.gallery_image_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: game_article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.game_article (
    article_id bigint NOT NULL,
    developer character varying(200),
    engine character varying(100),
    release_date date
);


--
-- Name: game_package; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.game_package (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    platform character varying(32) NOT NULL,
    architecture character varying(32) DEFAULT 'ANY'::character varying NOT NULL,
    version_name character varying(64),
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_game_package_platform CHECK (((platform)::text = ANY (ARRAY[('WINDOWS'::character varying)::text, ('MACOS'::character varying)::text, ('LINUX'::character varying)::text, ('ANDROID'::character varying)::text, ('IOS'::character varying)::text, ('WEB'::character varying)::text, ('OTHER'::character varying)::text]))),
    CONSTRAINT ck_game_package_position CHECK (("position" >= 0))
);


--
-- Name: game_package_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.game_package ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.game_package_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: literature_article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.literature_article (
    article_id bigint NOT NULL,
    word_count integer DEFAULT 0 NOT NULL,
    reading_minutes integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_literature_counts CHECK (((word_count >= 0) AND (reading_minutes >= 0)))
);


--
-- Name: media_asset; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_asset (
    id bigint NOT NULL,
    owner_id bigint NOT NULL,
    storage_provider character varying(32) NOT NULL,
    bucket_name character varying(128) DEFAULT ''::character varying NOT NULL,
    storage_key character varying(1024) NOT NULL,
    original_filename character varying(255),
    media_kind character varying(24) NOT NULL,
    mime_type character varying(127) NOT NULL,
    byte_size bigint NOT NULL,
    sha256 character(64) NOT NULL,
    width integer,
    height integer,
    duration_ms bigint,
    status character varying(24) DEFAULT 'UPLOADING'::character varying NOT NULL,
    metadata jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    provider_object_id character varying(255),
    CONSTRAINT ck_media_asset_dimensions CHECK ((((width IS NULL) OR (width > 0)) AND ((height IS NULL) OR (height > 0)))),
    CONSTRAINT ck_media_asset_duration CHECK (((duration_ms IS NULL) OR (duration_ms >= 0))),
    CONSTRAINT ck_media_asset_kind CHECK (((media_kind)::text = ANY (ARRAY[('IMAGE'::character varying)::text, ('VIDEO'::character varying)::text, ('AUDIO'::character varying)::text, ('SUBTITLE'::character varying)::text, ('LYRICS'::character varying)::text, ('ARCHIVE'::character varying)::text, ('DOCUMENT'::character varying)::text, ('OTHER'::character varying)::text]))),
    CONSTRAINT ck_media_asset_metadata_object CHECK ((jsonb_typeof(metadata) = 'object'::text)),
    CONSTRAINT ck_media_asset_sha256 CHECK ((sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_media_asset_size CHECK ((byte_size >= 0)),
    CONSTRAINT ck_media_asset_status CHECK (((status)::text = ANY (ARRAY[('UPLOADING'::character varying)::text, ('PROCESSING'::character varying)::text, ('READY'::character varying)::text, ('FAILED'::character varying)::text, ('QUARANTINED'::character varying)::text, ('DELETED'::character varying)::text])))
);


--
-- Name: media_asset_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.media_asset ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.media_asset_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: media_upload_part; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_upload_part (
    session_id uuid NOT NULL,
    part_number integer NOT NULL,
    byte_size bigint NOT NULL,
    etag character varying(255),
    uploaded_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_media_upload_part_number CHECK (((part_number >= 1) AND (part_number <= 10000))),
    CONSTRAINT ck_media_upload_part_size CHECK ((byte_size > 0))
);


--
-- Name: TABLE media_upload_part; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.media_upload_part IS '上传会话已确认分片。直传 provider 完成前仍以 ListParts 全量核对为准，本表用于断点续传恢复提示；代理 provider 以本表为权威。';


--
-- Name: media_upload_session; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_upload_session (
    session_id uuid NOT NULL,
    owner_id bigint NOT NULL,
    storage_provider character varying(32) NOT NULL,
    bucket_name character varying(128) DEFAULT ''::character varying NOT NULL,
    storage_key character varying(1024) NOT NULL,
    original_filename character varying(255) NOT NULL,
    media_kind character varying(24) NOT NULL,
    expected_mime_type character varying(127) NOT NULL,
    expected_size bigint NOT NULL,
    status character varying(24) DEFAULT 'CREATED'::character varying NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    asset_id bigint,
    failure_reason character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    uploaded_at timestamp with time zone,
    completed_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    upload_strategy character varying(32),
    part_size bigint,
    total_parts integer,
    provider_upload_id character varying(255),
    idempotency_key uuid,
    last_activity_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    aborted_at timestamp with time zone,
    failure_code character varying(64),
    CONSTRAINT ck_media_upload_aborted CHECK (((((status)::text = 'ABORTED'::text) AND (aborted_at IS NOT NULL)) OR ((status)::text <> 'ABORTED'::text))),
    CONSTRAINT ck_media_upload_completion CHECK (((((status)::text = 'COMPLETED'::text) AND (asset_id IS NOT NULL) AND (completed_at IS NOT NULL)) OR (((status)::text <> 'COMPLETED'::text) AND (asset_id IS NULL) AND (completed_at IS NULL)))),
    CONSTRAINT ck_media_upload_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_media_upload_kind CHECK (((media_kind)::text = ANY (ARRAY[('IMAGE'::character varying)::text, ('VIDEO'::character varying)::text, ('AUDIO'::character varying)::text, ('SUBTITLE'::character varying)::text, ('LYRICS'::character varying)::text, ('ARCHIVE'::character varying)::text, ('DOCUMENT'::character varying)::text, ('OTHER'::character varying)::text]))),
    CONSTRAINT ck_media_upload_part_layout CHECK ((((upload_strategy IS NULL) AND (part_size IS NULL) AND (total_parts IS NULL)) OR (((upload_strategy)::text = ANY (ARRAY[('DIRECT_MULTIPART'::character varying)::text, ('PROXY_MULTIPART'::character varying)::text, ('MANAGED_MULTIPART'::character varying)::text])) AND (part_size > 0) AND (total_parts > 0) AND (total_parts <= 10000) AND ((part_size * (total_parts - 1)) < expected_size) AND ((part_size * total_parts) >= expected_size)))),
    CONSTRAINT ck_media_upload_size CHECK ((expected_size > 0)),
    CONSTRAINT ck_media_upload_status CHECK (((status)::text = ANY (ARRAY[('CREATED'::character varying)::text, ('UPLOADING'::character varying)::text, ('UPLOADED'::character varying)::text, ('COMPLETED'::character varying)::text, ('EXPIRED'::character varying)::text, ('FAILED'::character varying)::text, ('ABORTED'::character varying)::text])))
);


--
-- Name: music_article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.music_article (
    article_id bigint NOT NULL,
    album_title character varying(200),
    album_artist character varying(200),
    release_date date
);


--
-- Name: music_lyrics; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.music_lyrics (
    id bigint NOT NULL,
    track_id bigint NOT NULL,
    language_tag character varying(35) NOT NULL,
    lyrics_format character varying(16) NOT NULL,
    content_text text,
    source_asset_id bigint,
    offset_ms integer DEFAULT 0 NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_music_lyrics_format CHECK (((lyrics_format)::text = ANY (ARRAY[('PLAIN'::character varying)::text, ('LRC'::character varying)::text, ('TTML'::character varying)::text]))),
    CONSTRAINT ck_music_lyrics_source CHECK (((content_text IS NOT NULL) OR (source_asset_id IS NOT NULL)))
);


--
-- Name: music_lyrics_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.music_lyrics ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.music_lyrics_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: music_track; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.music_track (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    title character varying(200) NOT NULL,
    artist character varying(200),
    disc_number smallint DEFAULT 1 NOT NULL,
    track_number smallint NOT NULL,
    "position" integer NOT NULL,
    audio_asset_id bigint NOT NULL,
    cover_asset_id bigint,
    duration_ms bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_music_track_duration CHECK (((duration_ms IS NULL) OR (duration_ms >= 0))),
    CONSTRAINT ck_music_track_numbers CHECK (((disc_number > 0) AND (track_number > 0) AND ("position" >= 0))),
    CONSTRAINT ck_music_track_title CHECK ((length(btrim((title)::text)) > 0))
);


--
-- Name: music_track_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.music_track ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.music_track_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: tag; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.tag (
    id bigint NOT NULL,
    name character varying(60) NOT NULL,
    normalized_name character varying(60) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_tag_name CHECK (((length(btrim((name)::text)) > 0) AND (length(btrim((normalized_name)::text)) > 0)))
);


--
-- Name: tag_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.tag ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.tag_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: taxonomy_dimension; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.taxonomy_dimension (
    id bigint NOT NULL,
    article_type character varying(16) NOT NULL,
    dimension_key character varying(64) NOT NULL,
    name_zh character varying(100) NOT NULL,
    name_en character varying(100) NOT NULL,
    description character varying(1000),
    selection_mode character varying(16) DEFAULT 'MULTI'::character varying NOT NULL,
    active boolean DEFAULT true NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_taxonomy_dimension_key CHECK (((dimension_key)::text ~ '^[a-z0-9]+([_-][a-z0-9]+)*$'::text)),
    CONSTRAINT ck_taxonomy_dimension_position CHECK (("position" >= 0)),
    CONSTRAINT ck_taxonomy_dimension_selection CHECK (((selection_mode)::text = ANY ((ARRAY['SINGLE'::character varying, 'MULTI'::character varying])::text[]))),
    CONSTRAINT ck_taxonomy_dimension_type CHECK (((article_type)::text = ANY ((ARRAY['VIDEO'::character varying, 'MUSIC'::character varying, 'LITERATURE'::character varying, 'GAME'::character varying, 'GALLERY'::character varying])::text[])))
);


--
-- Name: TABLE taxonomy_dimension; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.taxonomy_dimension IS 'Dynamic taxonomy dimensions scoped to one fixed article_type. Examples include genre, format and length.';


--
-- Name: taxonomy_dimension_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.taxonomy_dimension ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.taxonomy_dimension_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: taxonomy_term; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.taxonomy_term (
    id bigint NOT NULL,
    dimension_id bigint NOT NULL,
    term_key character varying(64) NOT NULL,
    name_zh character varying(100) NOT NULL,
    name_en character varying(100) NOT NULL,
    description character varying(1000),
    parent_id bigint,
    active boolean DEFAULT true NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_taxonomy_term_key CHECK (((term_key)::text ~ '^[a-z0-9]+([_-][a-z0-9]+)*$'::text)),
    CONSTRAINT ck_taxonomy_term_position CHECK (("position" >= 0))
);


--
-- Name: TABLE taxonomy_term; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.taxonomy_term IS 'Dynamic taxonomy terms. Deactivate terms instead of deleting terms already used by articles.';


--
-- Name: taxonomy_term_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.taxonomy_term ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.taxonomy_term_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: video_article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.video_article (
    article_id bigint NOT NULL
);


--
-- Name: TABLE video_article; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.video_article IS 'VIDEO 类型的扩展锚点。当前没有自有业务列，但**不可删除**：video_episode.article_id 的外键指向本表，配合 enforce_article_extension_type 触发器共同保证「视频分集只能挂在 VIDEO 文章下」。删表会让该保证失效。';


--
-- Name: video_episode; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.video_episode (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    title character varying(200) NOT NULL,
    "position" integer NOT NULL,
    video_asset_id bigint NOT NULL,
    poster_asset_id bigint,
    duration_ms bigint,
    is_preview boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_video_episode_duration CHECK (((duration_ms IS NULL) OR (duration_ms >= 0))),
    CONSTRAINT ck_video_episode_position CHECK (("position" >= 0)),
    CONSTRAINT ck_video_episode_title CHECK ((length(btrim((title)::text)) > 0))
);


--
-- Name: video_episode_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.video_episode ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.video_episode_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: video_subtitle; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.video_subtitle (
    id bigint NOT NULL,
    episode_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    language_tag character varying(35) NOT NULL,
    label character varying(100),
    subtitle_format character varying(16) NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    "position" smallint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_video_subtitle_format CHECK (((subtitle_format)::text = ANY (ARRAY[('VTT'::character varying)::text, ('SRT'::character varying)::text, ('ASS'::character varying)::text, ('SSA'::character varying)::text, ('TTML'::character varying)::text]))),
    CONSTRAINT ck_video_subtitle_position CHECK (("position" >= 0))
);


--
-- Name: video_subtitle_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.video_subtitle ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.video_subtitle_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: board; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.board (
    id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    name character varying(64) NOT NULL,
    description character varying(255) DEFAULT ''::character varying NOT NULL,
    icon character varying(128) DEFAULT ''::character varying NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    topic_count bigint DEFAULT 0 NOT NULL,
    reply_count bigint DEFAULT 0 NOT NULL,
    last_topic_id bigint,
    last_active_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    follow_count bigint DEFAULT 0 NOT NULL,
    category_id bigint,
    view_access character varying(16) DEFAULT 'PUBLIC'::character varying NOT NULL,
    post_access character varying(16) DEFAULT 'SIGNIN'::character varying NOT NULL,
    CONSTRAINT ck_forum_board_counts CHECK (((topic_count >= 0) AND (reply_count >= 0))),
    CONSTRAINT ck_forum_board_follow_count CHECK ((follow_count >= 0)),
    CONSTRAINT ck_forum_board_post_access CHECK (((post_access)::text = ANY (ARRAY[('ALL'::character varying)::text, ('SIGNIN'::character varying)::text, ('VIP'::character varying)::text, ('MODERATOR'::character varying)::text]))),
    CONSTRAINT ck_forum_board_slug CHECK (((slug)::text ~ '^[a-z][a-z0-9-]{1,62}$'::text)),
    CONSTRAINT ck_forum_board_status CHECK (((status)::text = ANY (ARRAY[('ACTIVE'::character varying)::text, ('HIDDEN'::character varying)::text]))),
    CONSTRAINT ck_forum_board_view_access CHECK (((view_access)::text = ANY (ARRAY[('PUBLIC'::character varying)::text, ('SIGNIN'::character varying)::text, ('VIP'::character varying)::text])))
);


--
-- Name: TABLE board; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.board IS '论坛版块。slug 是路由标识；计数列由写路径同事务维护。';


--
-- Name: COLUMN board.post_access; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.board.post_access IS '发帖门槛：ALL 不限 / SIGNIN 登录 / VIP 会员 / MODERATOR 仅版主（公告版）。老站对应 plate add_limit。';


--
-- Name: board_category; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.board_category (
    id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    name character varying(64) NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE board_category; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.board_category IS '版块分类（老站 plate_cat），版块目录与版块页按它分组。';


--
-- Name: board_category_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.board_category ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.board_category_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: board_follow; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.board_follow (
    board_id bigint NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE board_follow; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.board_follow IS '版块关注。计数冗余在 board.follow_count。';


--
-- Name: board_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.board ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.board_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: board_moderator; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.board_moderator (
    board_id bigint NOT NULL,
    user_id bigint NOT NULL,
    granted_by bigint NOT NULL,
    granted_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE board_moderator; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.board_moderator IS '版块版主。授权范围见 V23 迁移注释：仅限本版块的日常治理，不含全站动作。';


--
-- Name: moderation_event; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.moderation_event (
    id bigint NOT NULL,
    target_type character varying(16) NOT NULL,
    target_id bigint NOT NULL,
    operator_id bigint NOT NULL,
    action character varying(24) NOT NULL,
    detail character varying(500) DEFAULT ''::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_moderation_target CHECK (((target_type)::text = ANY (ARRAY[('TOPIC'::character varying)::text, ('REPLY'::character varying)::text, ('BOARD'::character varying)::text, ('CATEGORY'::character varying)::text])))
);


--
-- Name: TABLE moderation_event; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.moderation_event IS '论坛管理端处置审计。与状态变更同事务写入。';


--
-- Name: COLUMN moderation_event.target_type; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.moderation_event.target_type IS '处置目标类型：TOPIC 帖子 / REPLY 回复 / BOARD 版块 / CATEGORY 版块分类';


--
-- Name: moderation_event_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.moderation_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.moderation_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: moderator_application; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.moderator_application (
    id bigint NOT NULL,
    board_id bigint NOT NULL,
    user_id bigint NOT NULL,
    reason character varying(500) DEFAULT ''::character varying NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    handled_by bigint,
    handled_at timestamp with time zone,
    handled_note character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_moderator_application_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('APPROVED'::character varying)::text, ('REJECTED'::character varying)::text])))
);


--
-- Name: TABLE moderator_application; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.moderator_application IS '版主申请收件箱。批准只是触发 V23 的 board_moderator 授权，任免权仍只在管理员手里。';


--
-- Name: moderator_application_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.moderator_application ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.moderator_application_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: poll; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.poll (
    id bigint NOT NULL,
    topic_id bigint NOT NULL,
    kind character varying(16) DEFAULT 'SINGLE'::character varying NOT NULL,
    end_at timestamp with time zone,
    voter_count bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_poll_kind CHECK (((kind)::text = ANY (ARRAY[('SINGLE'::character varying)::text, ('MULTIPLE'::character varying)::text, ('PK'::character varying)::text]))),
    CONSTRAINT ck_forum_poll_voter_count CHECK ((voter_count >= 0))
);


--
-- Name: TABLE poll; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.poll IS '帖子投票（一帖至多一个）。kind=PK 是双选对决；end_at 为空表示永久有效。';


--
-- Name: poll_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.poll ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.poll_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: poll_option; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.poll_option (
    id bigint NOT NULL,
    poll_id bigint NOT NULL,
    label character varying(64) NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    vote_count bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_forum_poll_option_count CHECK ((vote_count >= 0)),
    CONSTRAINT ck_forum_poll_option_label CHECK (((length(btrim((label)::text)) >= 1) AND (length(btrim((label)::text)) <= 64)))
);


--
-- Name: poll_option_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.poll_option ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.poll_option_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: poll_vote; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.poll_vote (
    poll_id bigint NOT NULL,
    option_id bigint NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE poll_vote; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.poll_vote IS '投票明细。单选/PK 每人一行，多选每人多行；(poll,user) 是否已投由应用层判定。';


--
-- Name: reply; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.reply (
    id bigint NOT NULL,
    topic_id bigint NOT NULL,
    author_id bigint NOT NULL,
    parent_reply_id bigint,
    reply_to_user_id bigint,
    floor_no integer,
    content_html text NOT NULL,
    status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL,
    reaction_count bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    highlighted boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_forum_reply_content CHECK (((length(content_html) >= 1) AND (length(content_html) <= 50000))),
    CONSTRAINT ck_forum_reply_floor CHECK (((parent_reply_id IS NULL) = (floor_no IS NOT NULL))),
    CONSTRAINT ck_forum_reply_status CHECK (((status)::text = ANY (ARRAY[('PUBLISHED'::character varying)::text, ('HIDDEN'::character varying)::text, ('DELETED'::character varying)::text])))
);


--
-- Name: TABLE reply; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.reply IS '论坛回复。parent_reply_id 为空是主楼（占楼层号），否则是一层楼中楼。';


--
-- Name: COLUMN reply.highlighted; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.reply.highlighted IS '版主标记的精彩回复，在帖子详情顶部单独成块展示。';


--
-- Name: reply_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.reply ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.reply_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: reply_reaction; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.reply_reaction (
    reply_id bigint NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: tag; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.tag (
    id bigint NOT NULL,
    kind character varying(8) NOT NULL,
    name character varying(24) NOT NULL,
    usage_count bigint DEFAULT 0 NOT NULL,
    created_by bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_tag_kind CHECK (((kind)::text = ANY (ARRAY[('TOPIC'::character varying)::text, ('TAG'::character varying)::text]))),
    CONSTRAINT ck_forum_tag_name CHECK (((length(btrim((name)::text)) >= 1) AND (length(btrim((name)::text)) <= 24))),
    CONSTRAINT ck_forum_tag_usage CHECK ((usage_count >= 0))
);


--
-- Name: TABLE tag; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.tag IS '论坛话题（TOPIC，一帖至多一个）与标签（TAG，一帖至多五个）；usage_count 由写路径维护。';


--
-- Name: tag_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.tag ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.tag_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: topic; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.topic (
    id bigint NOT NULL,
    board_id bigint NOT NULL,
    author_id bigint NOT NULL,
    title character varying(120) NOT NULL,
    content_html text NOT NULL,
    status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL,
    locked boolean DEFAULT false NOT NULL,
    pinned_scope character varying(16) DEFAULT 'NONE'::character varying NOT NULL,
    featured boolean DEFAULT false NOT NULL,
    view_count bigint DEFAULT 0 NOT NULL,
    reply_count bigint DEFAULT 0 NOT NULL,
    floor_counter bigint DEFAULT 0 NOT NULL,
    last_reply_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    last_reply_user_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    type character varying(16) DEFAULT 'DISCUSSION'::character varying NOT NULL,
    accepted_reply_id bigint,
    cover_image character varying(512) DEFAULT ''::character varying NOT NULL,
    favorite_count bigint DEFAULT 0 NOT NULL,
    view_access character varying(16) DEFAULT 'PUBLIC'::character varying NOT NULL,
    score_total integer DEFAULT 0 NOT NULL,
    hot_score integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_forum_topic_content CHECK (((length(content_html) >= 1) AND (length(content_html) <= 300000))),
    CONSTRAINT ck_forum_topic_favorite_count CHECK ((favorite_count >= 0)),
    CONSTRAINT ck_forum_topic_pinned CHECK (((pinned_scope)::text = ANY (ARRAY[('NONE'::character varying)::text, ('BOARD'::character varying)::text, ('GLOBAL'::character varying)::text]))),
    CONSTRAINT ck_forum_topic_status CHECK (((status)::text = ANY (ARRAY[('DRAFT'::character varying)::text, ('PUBLISHED'::character varying)::text, ('PENDING'::character varying)::text, ('REJECTED'::character varying)::text, ('HIDDEN'::character varying)::text, ('DELETED'::character varying)::text]))),
    CONSTRAINT ck_forum_topic_title CHECK (((length(btrim((title)::text)) >= 2) AND (length(btrim((title)::text)) <= 120))),
    CONSTRAINT ck_forum_topic_type CHECK (((type)::text = ANY (ARRAY[('DISCUSSION'::character varying)::text, ('QUESTION'::character varying)::text]))),
    CONSTRAINT ck_forum_topic_view_access CHECK (((view_access)::text = ANY (ARRAY[('PUBLIC'::character varying)::text, ('SIGNIN'::character varying)::text, ('REPLY'::character varying)::text, ('VIP'::character varying)::text])))
);


--
-- Name: TABLE topic; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.topic IS '论坛主题帖。content_html 为服务端净化后的富文本；floor_counter 是主楼楼层取号器。';


--
-- Name: COLUMN topic.hot_score; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.topic.hot_score IS '热度排序值 = 静态互动分（浏览/收藏/回复/点赞/评分加权）+ 随时间衰减的新帖加成；由 ForumTopicService 每 10 分钟重算，发帖/回帖/评分时会即时刷新单帖。';


--
-- Name: topic_favorite; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.topic_favorite (
    topic_id bigint NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE topic_favorite; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.topic_favorite IS '帖子收藏。计数冗余在 topic.favorite_count。';


--
-- Name: topic_id_seq; Type: SEQUENCE; Schema: forum; Owner: -
--

ALTER TABLE forum.topic ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME forum.topic_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: topic_score; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.topic_score (
    topic_id bigint NOT NULL,
    user_id bigint NOT NULL,
    score smallint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_topic_score_range CHECK (((score >= '-5'::integer) AND (score <= 5) AND (score <> 0)))
);


--
-- Name: TABLE topic_score; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.topic_score IS '帖子评分明细，每人对每帖累计 ±5；forum.topic.score_total 是本表按帖求和的缓存值。';


--
-- Name: topic_tag; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.topic_tag (
    topic_id bigint NOT NULL,
    tag_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: topic_view_dedup; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.topic_view_dedup (
    topic_id bigint NOT NULL,
    viewer_key character varying(64) NOT NULL,
    viewed_on date NOT NULL
);


--
-- Name: TABLE topic_view_dedup; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.topic_view_dedup IS '帖子浏览去重（按天）。定时清理，仅保留近两天。';


--
-- Name: experience_entry; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.experience_entry (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    task_code character varying(64),
    amount bigint NOT NULL,
    experience_after bigint NOT NULL,
    business_type character varying(64) NOT NULL,
    business_key character varying(160) NOT NULL,
    operator_user_id bigint,
    description character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_experience_entry_after_non_negative CHECK ((experience_after >= 0))
);


--
-- Name: experience_entry_id_seq; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.experience_entry ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.experience_entry_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: level_rule; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.level_rule (
    id bigint NOT NULL,
    icon character varying(255),
    level integer NOT NULL,
    min_exp integer NOT NULL,
    name character varying(255),
    privileges text,
    CONSTRAINT ck_level_rule_non_negative CHECK (((level >= 1) AND (min_exp >= 0)))
);


--
-- Name: TABLE level_rule; Type: COMMENT; Schema: growth; Owner: -
--

COMMENT ON TABLE growth.level_rule IS '等级阈值规则。min_exp 是达到该等级所需的最低经验；UserGrowthService.resolveLevel() 取满足 experience >= min_exp 的最高等级。本表为空会让所有用户被判为 1 级，不可清空。';


--
-- Name: reward_fact; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.reward_fact (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    business_type character varying(64) NOT NULL,
    business_key character varying(160) NOT NULL,
    task_code character varying(64),
    experience_amount bigint DEFAULT 0 NOT NULL,
    points_amount bigint DEFAULT 0 NOT NULL,
    operator_user_id bigint,
    description character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: reward_fact_id_seq; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.reward_fact ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.reward_fact_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: sign_in_config; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.sign_in_config (
    id bigint NOT NULL,
    day_number integer NOT NULL,
    extra_reward text,
    is_cycle_end boolean,
    reward_exp integer,
    reward_points integer,
    CONSTRAINT ck_sign_in_config_day CHECK (((day_number >= 1) AND (day_number <= 31))),
    CONSTRAINT ck_sign_in_config_reward CHECK (((COALESCE(reward_exp, 0) >= 0) AND (COALESCE(reward_points, 0) >= 0)))
);


--
-- Name: TABLE sign_in_config; Type: COMMENT; Schema: growth; Owner: -
--

COMMENT ON TABLE growth.sign_in_config IS '签到周期奖励配置。周期长度 = max(day_number)；UserGrowthService 按连续天数在周期内取模定位当天奖励。为空时回退到硬编码的 5 经验 / 5 积分。';


--
-- Name: sign_in_record; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.sign_in_record (
    id bigint NOT NULL,
    continue_days integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    cycle_day integer DEFAULT 0 NOT NULL,
    reward_exp integer DEFAULT 0 NOT NULL,
    reward_points integer DEFAULT 0 NOT NULL,
    sign_in_date date NOT NULL,
    user_id bigint NOT NULL
);


--
-- Name: sign_in_state; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.sign_in_state (
    id bigint NOT NULL,
    continue_days integer,
    last_sign_in_date date,
    updated_at timestamp with time zone,
    user_id bigint NOT NULL
);


--
-- Name: sys_level_rule_id_seq1; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.level_rule ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.sys_level_rule_id_seq1
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: sys_signin_config_id_seq1; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.sign_in_config ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.sys_signin_config_id_seq1
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: task_rule; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.task_rule (
    id bigint NOT NULL,
    daily_limit integer DEFAULT 0 NOT NULL,
    description character varying(255),
    exp_reward integer DEFAULT 0 NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    name character varying(255),
    points_reward integer DEFAULT 0 NOT NULL,
    task_code character varying(255) NOT NULL,
    type character varying(20) DEFAULT 'DAILY'::character varying NOT NULL,
    CONSTRAINT ck_sys_task_rule_reward CHECK (((daily_limit >= 0) AND (exp_reward >= 0) AND (points_reward >= 0))),
    CONSTRAINT ck_sys_task_rule_type CHECK (((type)::text = ANY (ARRAY[('DAILY'::character varying)::text, ('ONCE'::character varying)::text])))
);


--
-- Name: sys_task_rule_id_seq1; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.task_rule ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.sys_task_rule_id_seq1
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: tb_user_signin_id_seq1; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.sign_in_state ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.tb_user_signin_id_seq1
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: tb_user_signin_record_id_seq1; Type: SEQUENCE; Schema: growth; Owner: -
--

ALTER TABLE growth.sign_in_record ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME growth.tb_user_signin_record_id_seq1
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: user_growth_account; Type: TABLE; Schema: growth; Owner: -
--

CREATE TABLE growth.user_growth_account (
    user_id bigint NOT NULL,
    level integer DEFAULT 1 NOT NULL,
    experience bigint DEFAULT 0 NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_user_growth_account_non_negative CHECK (((level >= 1) AND (experience >= 0)))
);


--
-- Name: auth_session; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.auth_session (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    family_id bigint NOT NULL,
    refresh_selector character varying(43) NOT NULL,
    refresh_verifier_hash character varying(64) NOT NULL,
    token_version bigint NOT NULL,
    issued_at timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    rotated_at timestamp with time zone,
    revoked_at timestamp with time zone,
    replaced_by_id bigint,
    CONSTRAINT ck_auth_session_revocation CHECK (((revoked_at IS NULL) OR (expires_at > revoked_at))),
    CONSTRAINT ck_auth_session_rotation CHECK ((((rotated_at IS NULL) AND (replaced_by_id IS NULL)) OR ((rotated_at IS NOT NULL) AND (replaced_by_id IS NOT NULL))))
);


--
-- Name: TABLE auth_session; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.auth_session IS '刷新令牌会话注册表（B6）。每次登录开一个 family；refresh 轮换一次并记录 replaced_by；检测到旧令牌重用即撤销整个 family（盗用信号）；logout 撤销 family。';


--
-- Name: COLUMN auth_session.refresh_selector; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.auth_session.refresh_selector IS '刷新令牌查询键（明文，客户端持有 selector.verifier）；43 字符 base64url。';


--
-- Name: COLUMN auth_session.refresh_verifier_hash; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.auth_session.refresh_verifier_hash IS 'SHA-256(verifier) 十六进制。库泄露时拖库者拿不到可重放的 verifier。';


--
-- Name: auth_session_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.auth_session ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.auth_session_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: content_access_pass; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.content_access_pass (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    max_rating character varying(16) NOT NULL,
    method character varying(32) NOT NULL,
    granted_by bigint,
    granted_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone,
    revoked_at timestamp with time zone,
    revoked_by bigint,
    note character varying(500),
    CONSTRAINT ck_content_access_pass_expiry CHECK (((expires_at IS NULL) OR (expires_at > granted_at))),
    CONSTRAINT ck_content_access_pass_method CHECK (((method)::text = ANY ((ARRAY['LEGACY_VIP'::character varying, 'ADMIN_GRANT'::character varying])::text[]))),
    CONSTRAINT ck_content_access_pass_rating CHECK (((max_rating)::text = ANY ((ARRAY['TEEN'::character varying, 'MATURE'::character varying, 'ADULT'::character varying])::text[]))),
    CONSTRAINT ck_content_access_pass_revocation CHECK (((revoked_at IS NULL) OR (revoked_at >= granted_at)))
);


--
-- Name: TABLE content_access_pass; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.content_access_pass IS '内容分级通行证：允许持有者浏览超出站点默认分级的内容。一个用户最多一条未撤销记录；到期自动失效（expires_at），撤销（revoked_at）保留为历史。有效分级判定集中在应用层。';


--
-- Name: content_access_pass_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.content_access_pass ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.content_access_pass_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: external_account; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.external_account (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    provider character varying(32) NOT NULL,
    provider_user_id character varying(255) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_external_account_provider CHECK (((provider)::text = ANY (ARRAY[('QQ'::character varying)::text, ('WECHAT'::character varying)::text])))
);


--
-- Name: external_account_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.external_account ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.external_account_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: user_account; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.user_account (
    id bigint NOT NULL,
    avatar character varying(255),
    banner character varying(255),
    bio character varying(255),
    birthday date,
    created_at timestamp with time zone NOT NULL,
    email character varying(255),
    gender character varying(255),
    ip_location character varying(255),
    location character varying(255),
    nickname character varying(255),
    password character varying(255) NOT NULL,
    phone character varying(255),
    privacy character varying(255),
    qq_id character varying(255),
    race character varying(255),
    role character varying(255) NOT NULL,
    status integer DEFAULT 1 NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    username character varying(255) NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    token_version bigint DEFAULT 0 NOT NULL,
    username_normalized character varying(64) GENERATED ALWAYS AS (lower(btrim((username)::text))) STORED,
    email_normalized character varying(254) GENERATED ALWAYS AS (NULLIF(lower(btrim((email)::text)), ''::text)) STORED,
    CONSTRAINT ck_tb_user_role CHECK (((role IS NULL) OR ((role)::text = ANY (ARRAY[('USER'::character varying)::text, ('EDITOR'::character varying)::text, ('MERCHANT'::character varying)::text, ('ADMIN'::character varying)::text, ('VIP'::character varying)::text])))),
    CONSTRAINT ck_tb_user_status CHECK ((status = ANY (ARRAY[0, 1]))),
    CONSTRAINT ck_user_account_email_length CHECK (((email_normalized IS NULL) OR (char_length((email_normalized)::text) <= 254))),
    CONSTRAINT ck_user_account_username_length CHECK (((char_length((username_normalized)::text) >= 1) AND (char_length((username_normalized)::text) <= 64)))
);


--
-- Name: tb_user_id_seq1; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.user_account ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.tb_user_id_seq1
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: user_follow; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.user_follow (
    id bigint NOT NULL,
    follower_id bigint NOT NULL,
    following_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_user_follow_not_self CHECK ((follower_id <> following_id))
);


--
-- Name: user_follow_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.user_follow ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.user_follow_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: article_reaction; Type: TABLE; Schema: interaction; Owner: -
--

CREATE TABLE interaction.article_reaction (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    user_id bigint NOT NULL,
    reaction_type character varying(24) DEFAULT 'LIKE'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_reaction_type CHECK (((reaction_type)::text = ANY (ARRAY[('LIKE'::character varying)::text, ('LOVE'::character varying)::text, ('HELPFUL'::character varying)::text])))
);


--
-- Name: article_reaction_id_seq; Type: SEQUENCE; Schema: interaction; Owner: -
--

ALTER TABLE interaction.article_reaction ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME interaction.article_reaction_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: comment; Type: TABLE; Schema: interaction; Owner: -
--

CREATE TABLE interaction.comment (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    user_id bigint NOT NULL,
    parent_id bigint,
    reply_to_user_id bigint,
    content_text character varying(4000) NOT NULL,
    status character varying(16) DEFAULT 'VISIBLE'::character varying NOT NULL,
    like_count bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    mention_user_ids bigint[] DEFAULT '{}'::bigint[] NOT NULL,
    content_html character varying(8000) DEFAULT ''::character varying NOT NULL,
    CONSTRAINT ck_comment_content CHECK ((length(btrim((content_text)::text)) > 0)),
    CONSTRAINT ck_comment_like_count CHECK ((like_count >= 0)),
    CONSTRAINT ck_comment_mentions CHECK ((cardinality(mention_user_ids) <= 10)),
    CONSTRAINT ck_comment_status CHECK (((status)::text = ANY (ARRAY[('VISIBLE'::character varying)::text, ('HIDDEN'::character varying)::text, ('DELETED'::character varying)::text, ('PENDING'::character varying)::text])))
);


--
-- Name: COLUMN comment.content_text; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.content_text IS '纯文本投影：通知摘要、列表回显与审核都读这一份，由 content_html 派生';


--
-- Name: COLUMN comment.mention_user_ids; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.mention_user_ids IS '被 @ 的用户 id（有序、去重、不含评论作者本人）。正文里对应的 "@昵称" 由前端按此列高亮。';


--
-- Name: COLUMN comment.content_html; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.content_html IS '净化后的富文本；空串表示这是一条纯文本老评论，按 content_text 渲染';


--
-- Name: comment_id_seq; Type: SEQUENCE; Schema: interaction; Owner: -
--

ALTER TABLE interaction.comment ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME interaction.comment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: comment_reaction; Type: TABLE; Schema: interaction; Owner: -
--

CREATE TABLE interaction.comment_reaction (
    comment_id bigint NOT NULL,
    user_id bigint NOT NULL,
    reaction_type character varying(24) DEFAULT 'LIKE'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_comment_reaction_type CHECK (((reaction_type)::text = 'LIKE'::text))
);


--
-- Name: user_wallet; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.user_wallet (
    user_id bigint NOT NULL,
    balance numeric(19,2) DEFAULT 0 NOT NULL,
    points bigint DEFAULT 0 NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_user_wallet_non_negative CHECK (((balance >= (0)::numeric) AND (points >= 0)))
);


--
-- Name: wallet_entry; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.wallet_entry (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    asset_type character varying(16) NOT NULL,
    amount numeric(19,2) NOT NULL,
    balance_before numeric(19,2) NOT NULL,
    balance_after numeric(19,2) NOT NULL,
    business_type character varying(64) NOT NULL,
    business_key character varying(160) NOT NULL,
    operator_user_id bigint,
    description character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_wallet_entry_after_non_negative CHECK ((balance_after >= (0)::numeric)),
    CONSTRAINT ck_wallet_entry_arithmetic CHECK (((balance_before + amount) = balance_after)),
    CONSTRAINT ck_wallet_entry_asset_type CHECK (((asset_type)::text = ANY (ARRAY[('BALANCE'::character varying)::text, ('POINTS'::character varying)::text]))),
    CONSTRAINT ck_wallet_entry_points_integral CHECK ((((asset_type)::text <> 'POINTS'::text) OR ((trunc(amount) = amount) AND (trunc(balance_before) = balance_before) AND (trunc(balance_after) = balance_after))))
);


--
-- Name: wallet_entry_id_seq; Type: SEQUENCE; Schema: ledger; Owner: -
--

ALTER TABLE ledger.wallet_entry ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME ledger.wallet_entry_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: chat_message; Type: TABLE; Schema: message; Owner: -
--

CREATE TABLE message.chat_message (
    id bigint NOT NULL,
    sender_id bigint NOT NULL,
    receiver_id bigint NOT NULL,
    content text NOT NULL,
    type integer DEFAULT 1 NOT NULL,
    status integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_chat_message_content CHECK ((length(btrim(content)) > 0)),
    CONSTRAINT ck_chat_message_participants CHECK ((sender_id <> receiver_id)),
    CONSTRAINT ck_chat_message_status CHECK ((status = ANY (ARRAY[0, 1, 2]))),
    CONSTRAINT ck_chat_message_type CHECK ((type >= 0))
);


--
-- Name: chat_message_id_seq; Type: SEQUENCE; Schema: message; Owner: -
--

ALTER TABLE message.chat_message ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME message.chat_message_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: danmaku; Type: TABLE; Schema: message; Owner: -
--

CREATE TABLE message.danmaku (
    id bigint NOT NULL,
    message_id uuid NOT NULL,
    episode_id bigint NOT NULL,
    user_id bigint,
    video_time_ms integer NOT NULL,
    content_text character varying(200) NOT NULL,
    color character varying(9) DEFAULT '#FFFFFF'::character varying NOT NULL,
    mode smallint DEFAULT 0 NOT NULL,
    status character varying(16) DEFAULT 'VISIBLE'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_danmaku_color CHECK (((color)::text ~ '^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$'::text)),
    CONSTRAINT ck_danmaku_content CHECK ((length(btrim((content_text)::text)) > 0)),
    CONSTRAINT ck_danmaku_mode CHECK ((mode = ANY (ARRAY[0, 1, 2]))),
    CONSTRAINT ck_danmaku_status CHECK (((status)::text = ANY (ARRAY[('VISIBLE'::character varying)::text, ('HIDDEN'::character varying)::text, ('DELETED'::character varying)::text, ('PENDING'::character varying)::text]))),
    CONSTRAINT ck_danmaku_video_time CHECK ((video_time_ms >= 0))
);


--
-- Name: danmaku_id_seq; Type: SEQUENCE; Schema: message; Owner: -
--

ALTER TABLE message.danmaku ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME message.danmaku_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: notification; Type: TABLE; Schema: message; Owner: -
--

CREATE TABLE message.notification (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    type character varying(32) NOT NULL,
    actor_id bigint,
    target_type character varying(16) DEFAULT ''::character varying NOT NULL,
    target_id character varying(64) DEFAULT ''::character varying NOT NULL,
    payload jsonb DEFAULT '{}'::jsonb NOT NULL,
    read_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    dedupe_key character varying(120)
);


--
-- Name: TABLE notification; Type: COMMENT; Schema: message; Owner: -
--

COMMENT ON TABLE message.notification IS '站内通知。type 形如 FORUM_REPLY / FORUM_ACCEPT / FORUM_TOPIC_APPROVED。';


--
-- Name: COLUMN notification.dedupe_key; Type: COMMENT; Schema: message; Owner: -
--

COMMENT ON COLUMN message.notification.dedupe_key IS '一次性通知的幂等键（形如 FORUM_TOPIC_LIKE:42:21）。NULL 表示该类通知不去重。';


--
-- Name: notification_id_seq; Type: SEQUENCE; Schema: message; Owner: -
--

ALTER TABLE message.notification ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME message.notification_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: outbox_event; Type: TABLE; Schema: message; Owner: -
--

CREATE TABLE message.outbox_event (
    id uuid NOT NULL,
    aggregate_type character varying(32) NOT NULL,
    aggregate_id character varying(64) NOT NULL,
    event_type character varying(64) NOT NULL,
    payload jsonb NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    available_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    locked_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    published_at timestamp with time zone,
    last_error character varying(500),
    CONSTRAINT ck_outbox_attempts CHECK ((attempts >= 0)),
    CONSTRAINT ck_outbox_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('PROCESSING'::character varying)::text, ('PUBLISHED'::character varying)::text, ('DEAD'::character varying)::text])))
);


--
-- Name: report; Type: TABLE; Schema: moderation; Owner: -
--

CREATE TABLE moderation.report (
    id bigint NOT NULL,
    target_type character varying(16) NOT NULL,
    target_id bigint NOT NULL,
    reporter_id bigint NOT NULL,
    reason character varying(32) NOT NULL,
    detail character varying(500) DEFAULT ''::character varying NOT NULL,
    status character varying(16) DEFAULT 'OPEN'::character varying NOT NULL,
    handled_by bigint,
    handled_note character varying(500) DEFAULT ''::character varying NOT NULL,
    handled_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_moderation_report_status CHECK (((status)::text = ANY (ARRAY[('OPEN'::character varying)::text, ('RESOLVED'::character varying)::text, ('DISMISSED'::character varying)::text]))),
    CONSTRAINT ck_moderation_report_target CHECK (((target_type)::text = ANY (ARRAY[('ARTICLE'::character varying)::text, ('TOPIC'::character varying)::text, ('REPLY'::character varying)::text, ('COMMENT'::character varying)::text, ('USER'::character varying)::text])))
);


--
-- Name: TABLE report; Type: COMMENT; Schema: moderation; Owner: -
--

COMMENT ON TABLE moderation.report IS '跨域举报。target_type 由各域的 ReportTargetResolver 认领；OPEN 状态每 (目标, 举报人) 唯一。';


--
-- Name: report_id_seq; Type: SEQUENCE; Schema: moderation; Owner: -
--

ALTER TABLE moderation.report ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME moderation.report_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: user_sanction; Type: TABLE; Schema: moderation; Owner: -
--

CREATE TABLE moderation.user_sanction (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    type character varying(16) DEFAULT 'MUTE'::character varying NOT NULL,
    reason character varying(500) DEFAULT ''::character varying NOT NULL,
    issued_by bigint NOT NULL,
    starts_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone,
    revoked_at timestamp with time zone,
    revoked_by bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_user_sanction_revoke CHECK (((revoked_at IS NULL) = (revoked_by IS NULL))),
    CONSTRAINT ck_user_sanction_type CHECK (((type)::text = 'MUTE'::text)),
    CONSTRAINT ck_user_sanction_window CHECK (((expires_at IS NULL) OR (expires_at > starts_at)))
);


--
-- Name: TABLE user_sanction; Type: COMMENT; Schema: moderation; Owner: -
--

COMMENT ON TABLE moderation.user_sanction IS '用户处置记录（当前仅禁言）。生效条件：revoked_at IS NULL 且 (expires_at IS NULL 或 > now())。';


--
-- Name: user_sanction_id_seq; Type: SEQUENCE; Schema: moderation; Owner: -
--

ALTER TABLE moderation.user_sanction ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME moderation.user_sanction_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: flyway_schema_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flyway_schema_history (
    installed_rank integer NOT NULL,
    version character varying(50),
    description character varying(200) NOT NULL,
    type character varying(20) NOT NULL,
    script character varying(1000) NOT NULL,
    checksum integer,
    installed_by character varying(100) NOT NULL,
    installed_on timestamp without time zone DEFAULT now() NOT NULL,
    execution_time integer NOT NULL,
    success boolean NOT NULL
);


--
-- Name: configuration; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.configuration (
    config_key character varying(255) NOT NULL,
    config_name character varying(255),
    config_value text,
    description character varying(255),
    CONSTRAINT ck_configuration_key CHECK ((length(btrim((config_key)::text)) > 0)),
    CONSTRAINT ck_configuration_value_json CHECK (((config_value IS NULL) OR (config_value IS JSON OBJECT)))
);


--
-- Name: storage_location; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.storage_location (
    id bigint NOT NULL,
    location_code character varying(64) NOT NULL,
    provider_kind character varying(32) NOT NULL,
    endpoint_origin character varying(255) DEFAULT ''::character varying NOT NULL,
    region character varying(64) DEFAULT ''::character varying NOT NULL,
    bucket_name character varying(128) DEFAULT ''::character varying NOT NULL,
    credential_reference character varying(128) DEFAULT ''::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    display_name character varying(128) DEFAULT ''::character varying NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    default_upload boolean DEFAULT false NOT NULL,
    delivery_mode character varying(32) DEFAULT 'application-stream'::character varying NOT NULL,
    delivery_base_url character varying(512) DEFAULT ''::character varying NOT NULL,
    settings_json text DEFAULT '{}'::text NOT NULL,
    encrypted_secrets text DEFAULT ''::text NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_storage_location_code CHECK (((location_code)::text ~ '^[a-z][a-z0-9-]{1,62}$'::text)),
    CONSTRAINT ck_storage_location_settings_json CHECK ((settings_json IS JSON OBJECT))
);


--
-- Name: TABLE storage_location; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON TABLE system.storage_location IS '对象存储位置目录。location_code 是资产持久化标识；provider_kind 由插件工厂解释；敏感配置使用 AES-GCM 密文保存。';


--
-- Name: media_storage_location_id_seq; Type: SEQUENCE; Schema: system; Owner: -
--

ALTER TABLE system.storage_location ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME system.media_storage_location_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: theme; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.theme (
    id character varying(64) NOT NULL,
    name character varying(100) NOT NULL,
    author character varying(100),
    author_id bigint,
    description character varying(500),
    preview_color character varying(32),
    is_public boolean DEFAULT false NOT NULL,
    allow_fork boolean DEFAULT true NOT NULL,
    fork_from_id character varying(64),
    tokens_json text,
    status integer DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_theme_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_theme_status CHECK ((status = ANY (ARRAY[0, 1]))),
    CONSTRAINT ck_theme_tokens_json CHECK (((tokens_json IS NULL) OR (tokens_json IS JSON OBJECT)))
);


--
-- Name: collection_article collection_article_pkey; Type: CONSTRAINT; Schema: collection; Owner: -
--

ALTER TABLE ONLY collection.collection_article
    ADD CONSTRAINT collection_article_pkey PRIMARY KEY (collection_id, article_id);


--
-- Name: user_collection user_collection_pkey; Type: CONSTRAINT; Schema: collection; Owner: -
--

ALTER TABLE ONLY collection.user_collection
    ADD CONSTRAINT user_collection_pkey PRIMARY KEY (id);


--
-- Name: article_asset article_asset_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_asset
    ADD CONSTRAINT article_asset_pkey PRIMARY KEY (id);


--
-- Name: article_command article_command_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_command
    ADD CONSTRAINT article_command_pkey PRIMARY KEY (request_id);


--
-- Name: article article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article
    ADD CONSTRAINT article_pkey PRIMARY KEY (id);


--
-- Name: article_review_event article_review_event_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_review_event
    ADD CONSTRAINT article_review_event_pkey PRIMARY KEY (id);


--
-- Name: article_stat article_stat_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_stat
    ADD CONSTRAINT article_stat_pkey PRIMARY KEY (article_id);


--
-- Name: article_tag article_tag_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_tag
    ADD CONSTRAINT article_tag_pkey PRIMARY KEY (article_id, tag_id);


--
-- Name: article_view_dedup article_view_dedup_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_view_dedup
    ADD CONSTRAINT article_view_dedup_pkey PRIMARY KEY (article_id, viewer_key, viewed_on);


--
-- Name: gallery_article gallery_article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_article
    ADD CONSTRAINT gallery_article_pkey PRIMARY KEY (article_id);


--
-- Name: gallery_image gallery_image_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_image
    ADD CONSTRAINT gallery_image_pkey PRIMARY KEY (id);


--
-- Name: game_article game_article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_article
    ADD CONSTRAINT game_article_pkey PRIMARY KEY (article_id);


--
-- Name: game_package game_package_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT game_package_pkey PRIMARY KEY (id);


--
-- Name: literature_article literature_article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_article
    ADD CONSTRAINT literature_article_pkey PRIMARY KEY (article_id);


--
-- Name: media_asset media_asset_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset
    ADD CONSTRAINT media_asset_pkey PRIMARY KEY (id);


--
-- Name: media_upload_session media_upload_session_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT media_upload_session_pkey PRIMARY KEY (session_id);


--
-- Name: music_article music_article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_article
    ADD CONSTRAINT music_article_pkey PRIMARY KEY (article_id);


--
-- Name: music_lyrics music_lyrics_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_lyrics
    ADD CONSTRAINT music_lyrics_pkey PRIMARY KEY (id);


--
-- Name: music_track music_track_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_track
    ADD CONSTRAINT music_track_pkey PRIMARY KEY (id);


--
-- Name: article_media pk_article_media; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_media
    ADD CONSTRAINT pk_article_media PRIMARY KEY (article_id, asset_id, role, source_kind, source_id);


--
-- Name: article_taxonomy pk_article_taxonomy; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_taxonomy
    ADD CONSTRAINT pk_article_taxonomy PRIMARY KEY (article_id, term_id);


--
-- Name: media_upload_part pk_media_upload_part; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_part
    ADD CONSTRAINT pk_media_upload_part PRIMARY KEY (session_id, part_number);


--
-- Name: tag tag_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag
    ADD CONSTRAINT tag_pkey PRIMARY KEY (id);


--
-- Name: taxonomy_dimension taxonomy_dimension_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_dimension
    ADD CONSTRAINT taxonomy_dimension_pkey PRIMARY KEY (id);


--
-- Name: taxonomy_term taxonomy_term_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT taxonomy_term_pkey PRIMARY KEY (id);


--
-- Name: article_asset uk_article_asset_role_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_asset
    ADD CONSTRAINT uk_article_asset_role_position UNIQUE (article_id, asset_role, "position");


--
-- Name: article uk_article_id_type; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article
    ADD CONSTRAINT uk_article_id_type UNIQUE (id, article_type);


--
-- Name: gallery_image uk_gallery_image_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_image
    ADD CONSTRAINT uk_gallery_image_position UNIQUE (article_id, "position");


--
-- Name: game_package uk_game_package_variant; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT uk_game_package_variant UNIQUE (article_id, platform, architecture, version_name);


--
-- Name: media_asset uk_media_asset_storage; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset
    ADD CONSTRAINT uk_media_asset_storage UNIQUE (storage_provider, bucket_name, storage_key);


--
-- Name: media_upload_session uk_media_upload_asset; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT uk_media_upload_asset UNIQUE (asset_id);


--
-- Name: media_upload_session uk_media_upload_storage; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT uk_media_upload_storage UNIQUE (storage_provider, bucket_name, storage_key);


--
-- Name: music_track uk_music_track_disc_track; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_track
    ADD CONSTRAINT uk_music_track_disc_track UNIQUE (article_id, disc_number, track_number);


--
-- Name: music_track uk_music_track_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_track
    ADD CONSTRAINT uk_music_track_position UNIQUE (article_id, "position");


--
-- Name: tag uk_tag_normalized_name; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag
    ADD CONSTRAINT uk_tag_normalized_name UNIQUE (normalized_name);


--
-- Name: taxonomy_dimension uk_taxonomy_dimension_key; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_dimension
    ADD CONSTRAINT uk_taxonomy_dimension_key UNIQUE (article_type, dimension_key);


--
-- Name: taxonomy_dimension uk_taxonomy_dimension_type_ref; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_dimension
    ADD CONSTRAINT uk_taxonomy_dimension_type_ref UNIQUE (id, article_type);


--
-- Name: taxonomy_term uk_taxonomy_term_dimension_ref; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT uk_taxonomy_term_dimension_ref UNIQUE (id, dimension_id);


--
-- Name: taxonomy_term uk_taxonomy_term_key; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT uk_taxonomy_term_key UNIQUE (dimension_id, term_key);


--
-- Name: video_episode uk_video_episode_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_episode
    ADD CONSTRAINT uk_video_episode_position UNIQUE (article_id, "position");


--
-- Name: video_subtitle uk_video_subtitle_language_asset; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_subtitle
    ADD CONSTRAINT uk_video_subtitle_language_asset UNIQUE (episode_id, language_tag, asset_id);


--
-- Name: video_article video_article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_article
    ADD CONSTRAINT video_article_pkey PRIMARY KEY (article_id);


--
-- Name: video_episode video_episode_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_episode
    ADD CONSTRAINT video_episode_pkey PRIMARY KEY (id);


--
-- Name: video_subtitle video_subtitle_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_subtitle
    ADD CONSTRAINT video_subtitle_pkey PRIMARY KEY (id);


--
-- Name: board_category board_category_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_category
    ADD CONSTRAINT board_category_pkey PRIMARY KEY (id);


--
-- Name: board_category board_category_slug_key; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_category
    ADD CONSTRAINT board_category_slug_key UNIQUE (slug);


--
-- Name: board_follow board_follow_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_follow
    ADD CONSTRAINT board_follow_pkey PRIMARY KEY (board_id, user_id);


--
-- Name: board_moderator board_moderator_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_moderator
    ADD CONSTRAINT board_moderator_pkey PRIMARY KEY (board_id, user_id);


--
-- Name: board board_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board
    ADD CONSTRAINT board_pkey PRIMARY KEY (id);


--
-- Name: moderation_event moderation_event_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.moderation_event
    ADD CONSTRAINT moderation_event_pkey PRIMARY KEY (id);


--
-- Name: moderator_application moderator_application_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.moderator_application
    ADD CONSTRAINT moderator_application_pkey PRIMARY KEY (id);


--
-- Name: poll_option poll_option_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_option
    ADD CONSTRAINT poll_option_pkey PRIMARY KEY (id);


--
-- Name: poll poll_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll
    ADD CONSTRAINT poll_pkey PRIMARY KEY (id);


--
-- Name: poll_vote poll_vote_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_vote
    ADD CONSTRAINT poll_vote_pkey PRIMARY KEY (poll_id, user_id, option_id);


--
-- Name: reply reply_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply
    ADD CONSTRAINT reply_pkey PRIMARY KEY (id);


--
-- Name: reply_reaction reply_reaction_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply_reaction
    ADD CONSTRAINT reply_reaction_pkey PRIMARY KEY (reply_id, user_id);


--
-- Name: tag tag_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.tag
    ADD CONSTRAINT tag_pkey PRIMARY KEY (id);


--
-- Name: topic_favorite topic_favorite_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_favorite
    ADD CONSTRAINT topic_favorite_pkey PRIMARY KEY (topic_id, user_id);


--
-- Name: topic topic_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic
    ADD CONSTRAINT topic_pkey PRIMARY KEY (id);


--
-- Name: topic_score topic_score_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_score
    ADD CONSTRAINT topic_score_pkey PRIMARY KEY (topic_id, user_id);


--
-- Name: topic_tag topic_tag_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_tag
    ADD CONSTRAINT topic_tag_pkey PRIMARY KEY (topic_id, tag_id);


--
-- Name: topic_view_dedup topic_view_dedup_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_view_dedup
    ADD CONSTRAINT topic_view_dedup_pkey PRIMARY KEY (topic_id, viewer_key, viewed_on);


--
-- Name: board uk_forum_board_slug; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board
    ADD CONSTRAINT uk_forum_board_slug UNIQUE (slug);


--
-- Name: poll uk_forum_poll_topic; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll
    ADD CONSTRAINT uk_forum_poll_topic UNIQUE (topic_id);


--
-- Name: tag uk_forum_tag_kind_name; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.tag
    ADD CONSTRAINT uk_forum_tag_kind_name UNIQUE (kind, name);


--
-- Name: experience_entry pk_experience_entry; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.experience_entry
    ADD CONSTRAINT pk_experience_entry PRIMARY KEY (id);


--
-- Name: level_rule pk_level_rule; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.level_rule
    ADD CONSTRAINT pk_level_rule PRIMARY KEY (id);


--
-- Name: reward_fact pk_reward_fact; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.reward_fact
    ADD CONSTRAINT pk_reward_fact PRIMARY KEY (id);


--
-- Name: sign_in_config pk_sign_in_config; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_config
    ADD CONSTRAINT pk_sign_in_config PRIMARY KEY (id);


--
-- Name: task_rule pk_sys_task_rule; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.task_rule
    ADD CONSTRAINT pk_sys_task_rule PRIMARY KEY (id);


--
-- Name: sign_in_state pk_tb_user_signin; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_state
    ADD CONSTRAINT pk_tb_user_signin PRIMARY KEY (id);


--
-- Name: sign_in_record pk_tb_user_signin_record; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_record
    ADD CONSTRAINT pk_tb_user_signin_record PRIMARY KEY (id);


--
-- Name: user_growth_account pk_user_growth_account; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.user_growth_account
    ADD CONSTRAINT pk_user_growth_account PRIMARY KEY (user_id);


--
-- Name: experience_entry uk_experience_entry_business; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.experience_entry
    ADD CONSTRAINT uk_experience_entry_business UNIQUE (user_id, business_key);


--
-- Name: level_rule uk_level_rule_level; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.level_rule
    ADD CONSTRAINT uk_level_rule_level UNIQUE (level);


--
-- Name: reward_fact uk_reward_fact_business; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.reward_fact
    ADD CONSTRAINT uk_reward_fact_business UNIQUE (user_id, business_key);


--
-- Name: sign_in_config uk_sign_in_config_day; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_config
    ADD CONSTRAINT uk_sign_in_config_day UNIQUE (day_number);


--
-- Name: sign_in_record uk_signin_user_date; Type: CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_record
    ADD CONSTRAINT uk_signin_user_date UNIQUE (user_id, sign_in_date);


--
-- Name: auth_session auth_session_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.auth_session
    ADD CONSTRAINT auth_session_pkey PRIMARY KEY (id);


--
-- Name: content_access_pass content_access_pass_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass
    ADD CONSTRAINT content_access_pass_pkey PRIMARY KEY (id);


--
-- Name: external_account pk_external_account; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.external_account
    ADD CONSTRAINT pk_external_account PRIMARY KEY (id);


--
-- Name: user_account pk_user_account; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_account
    ADD CONSTRAINT pk_user_account PRIMARY KEY (id);


--
-- Name: user_follow pk_user_follow; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_follow
    ADD CONSTRAINT pk_user_follow PRIMARY KEY (id);


--
-- Name: external_account uk_external_account_provider_subject; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.external_account
    ADD CONSTRAINT uk_external_account_provider_subject UNIQUE (provider, provider_user_id);


--
-- Name: external_account uk_external_account_user_provider; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.external_account
    ADD CONSTRAINT uk_external_account_user_provider UNIQUE (user_id, provider);


--
-- Name: user_account uk_user_account_email_normalized; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_account
    ADD CONSTRAINT uk_user_account_email_normalized UNIQUE (email_normalized);


--
-- Name: user_account uk_user_account_username_normalized; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_account
    ADD CONSTRAINT uk_user_account_username_normalized UNIQUE (username_normalized);


--
-- Name: user_follow uk_user_follow_pair; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_follow
    ADD CONSTRAINT uk_user_follow_pair UNIQUE (follower_id, following_id);


--
-- Name: article_reaction article_reaction_pkey; Type: CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.article_reaction
    ADD CONSTRAINT article_reaction_pkey PRIMARY KEY (id);


--
-- Name: comment comment_pkey; Type: CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment
    ADD CONSTRAINT comment_pkey PRIMARY KEY (id);


--
-- Name: comment_reaction comment_reaction_pkey; Type: CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment_reaction
    ADD CONSTRAINT comment_reaction_pkey PRIMARY KEY (comment_id, user_id, reaction_type);


--
-- Name: article_reaction uk_article_reaction_user_type; Type: CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.article_reaction
    ADD CONSTRAINT uk_article_reaction_user_type UNIQUE (article_id, user_id, reaction_type);


--
-- Name: user_wallet pk_user_wallet; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.user_wallet
    ADD CONSTRAINT pk_user_wallet PRIMARY KEY (user_id);


--
-- Name: wallet_entry pk_wallet_entry; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.wallet_entry
    ADD CONSTRAINT pk_wallet_entry PRIMARY KEY (id);


--
-- Name: wallet_entry uk_wallet_entry_business; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.wallet_entry
    ADD CONSTRAINT uk_wallet_entry_business UNIQUE (user_id, asset_type, business_key);


--
-- Name: danmaku danmaku_pkey; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.danmaku
    ADD CONSTRAINT danmaku_pkey PRIMARY KEY (id);


--
-- Name: notification notification_pkey; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.notification
    ADD CONSTRAINT notification_pkey PRIMARY KEY (id);


--
-- Name: outbox_event outbox_event_pkey; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.outbox_event
    ADD CONSTRAINT outbox_event_pkey PRIMARY KEY (id);


--
-- Name: chat_message pk_chat_message; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_message
    ADD CONSTRAINT pk_chat_message PRIMARY KEY (id);


--
-- Name: danmaku uk_danmaku_message_id; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.danmaku
    ADD CONSTRAINT uk_danmaku_message_id UNIQUE (message_id);


--
-- Name: report report_pkey; Type: CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.report
    ADD CONSTRAINT report_pkey PRIMARY KEY (id);


--
-- Name: user_sanction user_sanction_pkey; Type: CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.user_sanction
    ADD CONSTRAINT user_sanction_pkey PRIMARY KEY (id);


--
-- Name: flyway_schema_history flyway_schema_history_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flyway_schema_history
    ADD CONSTRAINT flyway_schema_history_pk PRIMARY KEY (installed_rank);


--
-- Name: storage_location media_storage_location_pkey; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.storage_location
    ADD CONSTRAINT media_storage_location_pkey PRIMARY KEY (id);


--
-- Name: configuration pk_configuration; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.configuration
    ADD CONSTRAINT pk_configuration PRIMARY KEY (config_key);


--
-- Name: theme pk_theme; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.theme
    ADD CONSTRAINT pk_theme PRIMARY KEY (id);


--
-- Name: storage_location uk_media_storage_location_code; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.storage_location
    ADD CONSTRAINT uk_media_storage_location_code UNIQUE (location_code);


--
-- Name: idx_collection_article_article; Type: INDEX; Schema: collection; Owner: -
--

CREATE INDEX idx_collection_article_article ON collection.collection_article USING btree (article_id, created_at DESC);


--
-- Name: uk_user_collection_default; Type: INDEX; Schema: collection; Owner: -
--

CREATE UNIQUE INDEX uk_user_collection_default ON collection.user_collection USING btree (owner_id) WHERE is_default;


--
-- Name: uk_user_collection_name; Type: INDEX; Schema: collection; Owner: -
--

CREATE UNIQUE INDEX uk_user_collection_name ON collection.user_collection USING btree (owner_id, lower((name)::text));


--
-- Name: idx_article_asset_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_asset_asset ON content.article_asset USING btree (asset_id);


--
-- Name: idx_article_author_latest; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_author_latest ON content.article USING btree (author_id, created_at DESC, id DESC) WHERE (deleted_at IS NULL);


--
-- Name: idx_article_author_status_updated; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_author_status_updated ON content.article USING btree (author_id, status, updated_at DESC, id DESC) WHERE (deleted_at IS NULL);


--
-- Name: idx_article_command_actor_created; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_command_actor_created ON content.article_command USING btree (actor_id, created_at DESC);


--
-- Name: idx_article_command_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_command_article ON content.article_command USING btree (article_id) WHERE (article_id IS NOT NULL);


--
-- Name: idx_article_cover_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_cover_asset ON content.article USING btree (cover_asset_id) WHERE ((cover_asset_id IS NOT NULL) AND (deleted_at IS NULL));


--
-- Name: idx_article_media_article_role; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_media_article_role ON content.article_media USING btree (article_id, role, "position", asset_id);


--
-- Name: idx_article_media_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_media_asset ON content.article_media USING btree (asset_id);


--
-- Name: idx_article_media_source; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_media_source ON content.article_media USING btree (source_kind, source_id);


--
-- Name: idx_article_public_latest; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_public_latest ON content.article USING btree (published_at DESC, id DESC) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_review_event_article_created; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_review_event_article_created ON content.article_review_event USING btree (article_id, created_at DESC, id DESC);


--
-- Name: idx_article_review_event_reviewer_created; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_review_event_reviewer_created ON content.article_review_event USING btree (reviewer_id, created_at DESC, id DESC);


--
-- Name: idx_article_review_queue; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_review_queue ON content.article USING btree (status, created_at DESC, id DESC) WHERE (deleted_at IS NULL);


--
-- Name: idx_article_search_vector; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_search_vector ON content.article USING gin (search_vector) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_stat_popular; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_stat_popular ON content.article_stat USING btree (view_count DESC, article_id DESC);


--
-- Name: idx_article_tag_tag_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_tag_tag_article ON content.article_tag USING btree (tag_id, article_id);


--
-- Name: idx_article_taxonomy_article_dimension; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_article_dimension ON content.article_taxonomy USING btree (article_id, dimension_id, "position", term_id);


--
-- Name: idx_article_taxonomy_article_type; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_article_type ON content.article_taxonomy USING btree (article_id, article_type);


--
-- Name: idx_article_taxonomy_dimension_type; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_dimension_type ON content.article_taxonomy USING btree (dimension_id, article_type);


--
-- Name: idx_article_taxonomy_term_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_term_article ON content.article_taxonomy USING btree (term_id, article_id);


--
-- Name: idx_article_taxonomy_term_dimension; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_term_dimension ON content.article_taxonomy USING btree (term_id, dimension_id);


--
-- Name: idx_article_title_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_title_trgm ON content.article USING gin (title public.gin_trgm_ops) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_type_public_latest; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_type_public_latest ON content.article USING btree (article_type, published_at DESC, id DESC) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_content_article_view_dedup_day; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_content_article_view_dedup_day ON content.article_view_dedup USING btree (viewed_on);


--
-- Name: idx_gallery_image_article_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_gallery_image_article_order ON content.gallery_image USING btree (article_id, "position", id);


--
-- Name: idx_gallery_image_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_gallery_image_asset ON content.gallery_image USING btree (image_asset_id);


--
-- Name: idx_gallery_thumbnail_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_gallery_thumbnail_asset ON content.gallery_image USING btree (thumbnail_asset_id) WHERE (thumbnail_asset_id IS NOT NULL);


--
-- Name: idx_game_package_article_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_game_package_article_order ON content.game_package USING btree (article_id, "position", id);


--
-- Name: idx_game_package_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_game_package_asset ON content.game_package USING btree (asset_id);


--
-- Name: idx_media_asset_owner_created; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_asset_owner_created ON content.media_asset USING btree (owner_id, created_at DESC, id DESC);


--
-- Name: idx_media_asset_owner_kind_ready_created; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_asset_owner_kind_ready_created ON content.media_asset USING btree (owner_id, media_kind, created_at DESC, id DESC) WHERE ((status)::text = 'READY'::text);


--
-- Name: idx_media_asset_sha256; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_asset_sha256 ON content.media_asset USING btree (sha256) WHERE ((status)::text <> 'DELETED'::text);


--
-- Name: idx_media_upload_expiry; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_expiry ON content.media_upload_session USING btree (expires_at) WHERE ((status)::text = ANY (ARRAY[('CREATED'::character varying)::text, ('UPLOADING'::character varying)::text, ('UPLOADED'::character varying)::text]));


--
-- Name: idx_media_upload_last_activity; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_last_activity ON content.media_upload_session USING btree (last_activity_at) WHERE ((status)::text = ANY (ARRAY[('CREATED'::character varying)::text, ('UPLOADING'::character varying)::text, ('UPLOADED'::character varying)::text]));


--
-- Name: idx_media_upload_owner_active; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_owner_active ON content.media_upload_session USING btree (owner_id, expires_at, session_id) WHERE ((status)::text = ANY (ARRAY[('CREATED'::character varying)::text, ('UPLOADING'::character varying)::text, ('UPLOADED'::character varying)::text]));


--
-- Name: idx_media_upload_owner_created; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_owner_created ON content.media_upload_session USING btree (owner_id, created_at DESC, session_id);


--
-- Name: idx_music_lyrics_source_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_lyrics_source_asset ON content.music_lyrics USING btree (source_asset_id) WHERE (source_asset_id IS NOT NULL);


--
-- Name: idx_music_lyrics_track; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_lyrics_track ON content.music_lyrics USING btree (track_id, language_tag, id);


--
-- Name: idx_music_track_article_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_article_order ON content.music_track USING btree (article_id, "position", id);


--
-- Name: idx_music_track_audio_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_audio_asset ON content.music_track USING btree (audio_asset_id);


--
-- Name: idx_music_track_cover_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_cover_asset ON content.music_track USING btree (cover_asset_id) WHERE (cover_asset_id IS NOT NULL);


--
-- Name: idx_taxonomy_term_dimension_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_taxonomy_term_dimension_order ON content.taxonomy_term USING btree (dimension_id, active, "position", id);


--
-- Name: idx_taxonomy_term_parent_dimension; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_taxonomy_term_parent_dimension ON content.taxonomy_term USING btree (parent_id, dimension_id) WHERE (parent_id IS NOT NULL);


--
-- Name: idx_video_episode_article_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_video_episode_article_order ON content.video_episode USING btree (article_id, "position", id);


--
-- Name: idx_video_episode_poster_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_video_episode_poster_asset ON content.video_episode USING btree (poster_asset_id) WHERE (poster_asset_id IS NOT NULL);


--
-- Name: idx_video_episode_video_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_video_episode_video_asset ON content.video_episode USING btree (video_asset_id);


--
-- Name: idx_video_subtitle_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_video_subtitle_asset ON content.video_subtitle USING btree (asset_id);


--
-- Name: idx_video_subtitle_episode_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_video_subtitle_episode_order ON content.video_subtitle USING btree (episode_id, "position", id);


--
-- Name: uk_article_slug_active; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_article_slug_active ON content.article USING btree (lower((slug)::text)) WHERE ((slug IS NOT NULL) AND (deleted_at IS NULL));


--
-- Name: uk_media_asset_provider_object; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_media_asset_provider_object ON content.media_asset USING btree (storage_provider, provider_object_id) WHERE (provider_object_id IS NOT NULL);


--
-- Name: uk_media_upload_idempotency; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_media_upload_idempotency ON content.media_upload_session USING btree (owner_id, idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: uk_music_lyrics_default_language; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_music_lyrics_default_language ON content.music_lyrics USING btree (track_id, language_tag) WHERE is_default;


--
-- Name: uk_video_subtitle_default_language; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_video_subtitle_default_language ON content.video_subtitle USING btree (episode_id, language_tag) WHERE is_default;


--
-- Name: idx_board_moderator_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_board_moderator_user ON forum.board_moderator USING btree (user_id);


--
-- Name: idx_forum_board_category; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_board_category ON forum.board USING btree (category_id, sort);


--
-- Name: idx_forum_board_follow_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_board_follow_user ON forum.board_follow USING btree (user_id);


--
-- Name: idx_forum_moderation_target; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_moderation_target ON forum.moderation_event USING btree (target_type, target_id, id DESC);


--
-- Name: idx_forum_moderator_application_status; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_moderator_application_status ON forum.moderator_application USING btree (status, created_at);


--
-- Name: idx_forum_poll_option_poll; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_poll_option_poll ON forum.poll_option USING btree (poll_id, sort, id);


--
-- Name: idx_forum_poll_vote_option; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_poll_vote_option ON forum.poll_vote USING btree (option_id);


--
-- Name: idx_forum_reply_highlighted; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_highlighted ON forum.reply USING btree (topic_id, id) WHERE (highlighted AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_reply_parent; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_parent ON forum.reply USING btree (parent_reply_id) WHERE (parent_reply_id IS NOT NULL);


--
-- Name: idx_forum_reply_topic; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_topic ON forum.reply USING btree (topic_id, id);


--
-- Name: idx_forum_topic_accepted_reply; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_accepted_reply ON forum.topic USING btree (accepted_reply_id) WHERE (accepted_reply_id IS NOT NULL);


--
-- Name: idx_forum_topic_author; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_author ON forum.topic USING btree (author_id, created_at DESC, id DESC);


--
-- Name: idx_forum_topic_board; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_board ON forum.topic USING btree (board_id);


--
-- Name: idx_forum_topic_board_stream; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_board_stream ON forum.topic USING btree (board_id, last_reply_at DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_favorite_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_favorite_user ON forum.topic_favorite USING btree (user_id, created_at DESC);


--
-- Name: idx_forum_topic_hot; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_hot ON forum.topic USING btree (hot_score DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_pinned; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_pinned ON forum.topic USING btree (board_id) WHERE (((pinned_scope)::text <> 'NONE'::text) AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_topic_score_rank; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_score_rank ON forum.topic USING btree (score_total DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_score_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_score_user ON forum.topic_score USING btree (user_id);


--
-- Name: idx_forum_topic_stream; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_stream ON forum.topic USING btree (last_reply_at DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_tag_tag; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_tag_tag ON forum.topic_tag USING btree (tag_id, topic_id DESC);


--
-- Name: idx_forum_topic_view_dedup_day; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_view_dedup_day ON forum.topic_view_dedup USING btree (viewed_on);


--
-- Name: uk_forum_moderator_application_pending; Type: INDEX; Schema: forum; Owner: -
--

CREATE UNIQUE INDEX uk_forum_moderator_application_pending ON forum.moderator_application USING btree (board_id, user_id) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: idx_experience_entry_operator; Type: INDEX; Schema: growth; Owner: -
--

CREATE INDEX idx_experience_entry_operator ON growth.experience_entry USING btree (operator_user_id) WHERE (operator_user_id IS NOT NULL);


--
-- Name: idx_experience_entry_task_created; Type: INDEX; Schema: growth; Owner: -
--

CREATE INDEX idx_experience_entry_task_created ON growth.experience_entry USING btree (user_id, task_code, created_at DESC) WHERE (task_code IS NOT NULL);


--
-- Name: idx_experience_entry_user_created; Type: INDEX; Schema: growth; Owner: -
--

CREATE INDEX idx_experience_entry_user_created ON growth.experience_entry USING btree (user_id, created_at DESC, id DESC);


--
-- Name: idx_reward_fact_operator; Type: INDEX; Schema: growth; Owner: -
--

CREATE INDEX idx_reward_fact_operator ON growth.reward_fact USING btree (operator_user_id) WHERE (operator_user_id IS NOT NULL);


--
-- Name: idx_reward_fact_user_task_created; Type: INDEX; Schema: growth; Owner: -
--

CREATE INDEX idx_reward_fact_user_task_created ON growth.reward_fact USING btree (user_id, task_code, created_at DESC, id DESC);


--
-- Name: uk_sys_task_rule_task_code; Type: INDEX; Schema: growth; Owner: -
--

CREATE UNIQUE INDEX uk_sys_task_rule_task_code ON growth.task_rule USING btree (task_code);


--
-- Name: uk_tb_user_signin_user_id; Type: INDEX; Schema: growth; Owner: -
--

CREATE UNIQUE INDEX uk_tb_user_signin_user_id ON growth.sign_in_state USING btree (user_id);


--
-- Name: idx_auth_session_expired; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_expired ON identity.auth_session USING btree (expires_at) WHERE (revoked_at IS NULL);


--
-- Name: idx_auth_session_replaced_by; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_replaced_by ON identity.auth_session USING btree (replaced_by_id);


--
-- Name: idx_auth_session_user_family; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_user_family ON identity.auth_session USING btree (user_id, family_id) WHERE (revoked_at IS NULL);


--
-- Name: idx_content_access_pass_granted_by; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_granted_by ON identity.content_access_pass USING btree (granted_by);


--
-- Name: idx_content_access_pass_revoked_by; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_revoked_by ON identity.content_access_pass USING btree (revoked_by);


--
-- Name: idx_content_access_pass_user; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_user ON identity.content_access_pass USING btree (user_id);


--
-- Name: idx_external_account_user; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_external_account_user ON identity.external_account USING btree (user_id);


--
-- Name: idx_user_account_email_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_email_trgm ON identity.user_account USING gin (email_normalized public.gin_trgm_ops);


--
-- Name: idx_user_account_nickname_lower_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_nickname_lower_trgm ON identity.user_account USING gin (lower((COALESCE(nickname, ''::character varying))::text) public.gin_trgm_ops);


--
-- Name: idx_user_account_nickname_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_nickname_trgm ON identity.user_account USING gin (nickname public.gin_trgm_ops);


--
-- Name: idx_user_account_username_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_username_trgm ON identity.user_account USING gin (username_normalized public.gin_trgm_ops);


--
-- Name: idx_user_follow_follower_created; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_follow_follower_created ON identity.user_follow USING btree (follower_id, created_at DESC, id DESC);


--
-- Name: idx_user_follow_following_created; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_follow_following_created ON identity.user_follow USING btree (following_id, created_at DESC, id DESC);


--
-- Name: uk_content_access_pass_active; Type: INDEX; Schema: identity; Owner: -
--

CREATE UNIQUE INDEX uk_content_access_pass_active ON identity.content_access_pass USING btree (user_id) WHERE (revoked_at IS NULL);


--
-- Name: uq_auth_session_selector; Type: INDEX; Schema: identity; Owner: -
--

CREATE UNIQUE INDEX uq_auth_session_selector ON identity.auth_session USING btree (refresh_selector);


--
-- Name: idx_article_reaction_user_created; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_article_reaction_user_created ON interaction.article_reaction USING btree (user_id, created_at DESC, id DESC);


--
-- Name: idx_comment_article_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_article_latest ON interaction.comment USING btree (article_id, created_at DESC, id DESC) WHERE ((status)::text = 'VISIBLE'::text);


--
-- Name: idx_comment_parent_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_parent_latest ON interaction.comment USING btree (parent_id, created_at, id) WHERE (parent_id IS NOT NULL);


--
-- Name: idx_comment_reaction_user_created; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_reaction_user_created ON interaction.comment_reaction USING btree (user_id, created_at DESC);


--
-- Name: idx_comment_reply_user; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_reply_user ON interaction.comment USING btree (reply_to_user_id) WHERE (reply_to_user_id IS NOT NULL);


--
-- Name: idx_comment_user_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_user_latest ON interaction.comment USING btree (user_id, created_at DESC, id DESC) WHERE ((status)::text = 'VISIBLE'::text);


--
-- Name: idx_wallet_entry_operator_created; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX idx_wallet_entry_operator_created ON ledger.wallet_entry USING btree (operator_user_id, created_at DESC) WHERE (operator_user_id IS NOT NULL);


--
-- Name: idx_wallet_entry_user_asset_created; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX idx_wallet_entry_user_asset_created ON ledger.wallet_entry USING btree (user_id, asset_type, created_at DESC, id DESC);


--
-- Name: idx_chat_message_receiver_sender; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_message_receiver_sender ON message.chat_message USING btree (receiver_id, sender_id, id DESC);


--
-- Name: idx_chat_message_sender_receiver; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_message_sender_receiver ON message.chat_message USING btree (sender_id, receiver_id, id DESC);


--
-- Name: idx_chat_message_unread; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_message_unread ON message.chat_message USING btree (receiver_id, sender_id, id DESC) WHERE (status < 2);


--
-- Name: idx_danmaku_episode_timeline; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_danmaku_episode_timeline ON message.danmaku USING btree (episode_id, video_time_ms, id) WHERE ((status)::text = 'VISIBLE'::text);


--
-- Name: idx_danmaku_user_created; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_danmaku_user_created ON message.danmaku USING btree (user_id, created_at DESC, id DESC) WHERE (user_id IS NOT NULL);


--
-- Name: idx_message_notification_unread; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_unread ON message.notification USING btree (user_id) WHERE (read_at IS NULL);


--
-- Name: idx_message_notification_user; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_user ON message.notification USING btree (user_id, id DESC);


--
-- Name: idx_outbox_dispatch; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_outbox_dispatch ON message.outbox_event USING btree (available_at, created_at, id) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: idx_outbox_processing_recovery; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_outbox_processing_recovery ON message.outbox_event USING btree (locked_at, id) WHERE ((status)::text = 'PROCESSING'::text);


--
-- Name: idx_outbox_retention; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_outbox_retention ON message.outbox_event USING btree (published_at, id) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: uk_message_notification_dedupe; Type: INDEX; Schema: message; Owner: -
--

CREATE UNIQUE INDEX uk_message_notification_dedupe ON message.notification USING btree (dedupe_key) WHERE (dedupe_key IS NOT NULL);


--
-- Name: idx_moderation_report_status; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_moderation_report_status ON moderation.report USING btree (status, id DESC);


--
-- Name: idx_moderation_report_target; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_moderation_report_target ON moderation.report USING btree (target_type, target_id);


--
-- Name: idx_moderation_report_type; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_moderation_report_type ON moderation.report USING btree (target_type, status, id DESC);


--
-- Name: idx_user_sanction_active; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_user_sanction_active ON moderation.user_sanction USING btree (user_id) WHERE (revoked_at IS NULL);


--
-- Name: idx_user_sanction_history; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_user_sanction_history ON moderation.user_sanction USING btree (user_id, created_at DESC);


--
-- Name: uk_moderation_report_open; Type: INDEX; Schema: moderation; Owner: -
--

CREATE UNIQUE INDEX uk_moderation_report_open ON moderation.report USING btree (target_type, target_id, reporter_id) WHERE ((status)::text = 'OPEN'::text);


--
-- Name: flyway_schema_history_s_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX flyway_schema_history_s_idx ON public.flyway_schema_history USING btree (success);


--
-- Name: idx_theme_author_created; Type: INDEX; Schema: system; Owner: -
--

CREATE INDEX idx_theme_author_created ON system.theme USING btree (author_id, created_at DESC);


--
-- Name: idx_theme_parent; Type: INDEX; Schema: system; Owner: -
--

CREATE INDEX idx_theme_parent ON system.theme USING btree (fork_from_id);


--
-- Name: idx_theme_public_created; Type: INDEX; Schema: system; Owner: -
--

CREATE INDEX idx_theme_public_created ON system.theme USING btree (created_at DESC) WHERE (is_public AND (status = 1));


--
-- Name: uk_storage_location_default_upload; Type: INDEX; Schema: system; Owner: -
--

CREATE UNIQUE INDEX uk_storage_location_default_upload ON system.storage_location USING btree (default_upload) WHERE default_upload;


--
-- Name: article_taxonomy trg_article_taxonomy_selection_mode; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_taxonomy_selection_mode BEFORE INSERT OR UPDATE OF article_id, dimension_id, term_id ON content.article_taxonomy FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_selection_mode();


--
-- Name: gallery_article trg_gallery_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_gallery_article_type BEFORE INSERT OR UPDATE OF article_id ON content.gallery_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('GALLERY');


--
-- Name: game_article trg_game_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_game_article_type BEFORE INSERT OR UPDATE OF article_id ON content.game_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('GAME');


--
-- Name: literature_article trg_literature_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_literature_article_type BEFORE INSERT OR UPDATE OF article_id ON content.literature_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('LITERATURE');


--
-- Name: music_article trg_music_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_music_article_type BEFORE INSERT OR UPDATE OF article_id ON content.music_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('MUSIC');


--
-- Name: article_asset trg_sync_media_article_asset; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_article_asset AFTER INSERT OR DELETE OR UPDATE ON content.article_asset FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_asset();


--
-- Name: article trg_sync_media_article_cover; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_article_cover AFTER INSERT OR UPDATE OF cover_asset_id ON content.article FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_cover();


--
-- Name: gallery_image trg_sync_media_gallery_image; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_gallery_image AFTER INSERT OR DELETE OR UPDATE ON content.gallery_image FOR EACH ROW EXECUTE FUNCTION content.sync_media_gallery_image();


--
-- Name: game_package trg_sync_media_game_package; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_game_package AFTER INSERT OR DELETE OR UPDATE ON content.game_package FOR EACH ROW EXECUTE FUNCTION content.sync_media_game_package();


--
-- Name: music_lyrics trg_sync_media_music_lyrics; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_music_lyrics AFTER INSERT OR DELETE OR UPDATE ON content.music_lyrics FOR EACH ROW EXECUTE FUNCTION content.sync_media_music_lyrics();


--
-- Name: music_track trg_sync_media_music_track; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_music_track AFTER INSERT OR DELETE OR UPDATE ON content.music_track FOR EACH ROW EXECUTE FUNCTION content.sync_media_music_track();


--
-- Name: video_episode trg_sync_media_video_episode; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_video_episode AFTER INSERT OR DELETE OR UPDATE ON content.video_episode FOR EACH ROW EXECUTE FUNCTION content.sync_media_video_episode();


--
-- Name: video_subtitle trg_sync_media_video_subtitle; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_video_subtitle AFTER INSERT OR DELETE OR UPDATE ON content.video_subtitle FOR EACH ROW EXECUTE FUNCTION content.sync_media_video_subtitle();


--
-- Name: taxonomy_dimension trg_taxonomy_dimension_mode_change; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_taxonomy_dimension_mode_change BEFORE UPDATE OF selection_mode ON content.taxonomy_dimension FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_dimension_mode_change();


--
-- Name: taxonomy_dimension trg_taxonomy_dimension_updated_at; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_taxonomy_dimension_updated_at BEFORE UPDATE ON content.taxonomy_dimension FOR EACH ROW EXECUTE FUNCTION content.touch_taxonomy_updated_at();


--
-- Name: taxonomy_term trg_taxonomy_term_hierarchy; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_taxonomy_term_hierarchy BEFORE INSERT OR UPDATE OF parent_id, dimension_id ON content.taxonomy_term FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_term_hierarchy();


--
-- Name: taxonomy_term trg_taxonomy_term_updated_at; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_taxonomy_term_updated_at BEFORE UPDATE ON content.taxonomy_term FOR EACH ROW EXECUTE FUNCTION content.touch_taxonomy_updated_at();


--
-- Name: video_article trg_video_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_video_article_type BEFORE INSERT OR UPDATE OF article_id ON content.video_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('VIDEO');


--
-- Name: collection_article fk_collection_article_article; Type: FK CONSTRAINT; Schema: collection; Owner: -
--

ALTER TABLE ONLY collection.collection_article
    ADD CONSTRAINT fk_collection_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: collection_article fk_collection_article_collection; Type: FK CONSTRAINT; Schema: collection; Owner: -
--

ALTER TABLE ONLY collection.collection_article
    ADD CONSTRAINT fk_collection_article_collection FOREIGN KEY (collection_id) REFERENCES collection.user_collection(id) ON DELETE CASCADE;


--
-- Name: user_collection fk_collection_user_collection_owner; Type: FK CONSTRAINT; Schema: collection; Owner: -
--

ALTER TABLE ONLY collection.user_collection
    ADD CONSTRAINT fk_collection_user_collection_owner FOREIGN KEY (owner_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: article_asset fk_article_asset_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_asset
    ADD CONSTRAINT fk_article_asset_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_asset fk_article_asset_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_asset
    ADD CONSTRAINT fk_article_asset_asset FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: article_command fk_article_command_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_command
    ADD CONSTRAINT fk_article_command_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE RESTRICT;


--
-- Name: article fk_article_cover_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article
    ADD CONSTRAINT fk_article_cover_asset FOREIGN KEY (cover_asset_id) REFERENCES content.media_asset(id) ON DELETE SET NULL;


--
-- Name: article_media fk_article_media_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_media
    ADD CONSTRAINT fk_article_media_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_media fk_article_media_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_media
    ADD CONSTRAINT fk_article_media_asset FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE CASCADE;


--
-- Name: article_review_event fk_article_review_event_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_review_event
    ADD CONSTRAINT fk_article_review_event_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_review_event fk_article_review_event_reviewer; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_review_event
    ADD CONSTRAINT fk_article_review_event_reviewer FOREIGN KEY (reviewer_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: article_stat fk_article_stat_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_stat
    ADD CONSTRAINT fk_article_stat_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_tag fk_article_tag_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_tag
    ADD CONSTRAINT fk_article_tag_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_tag fk_article_tag_tag; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_tag
    ADD CONSTRAINT fk_article_tag_tag FOREIGN KEY (tag_id) REFERENCES content.tag(id) ON DELETE RESTRICT;


--
-- Name: article_taxonomy fk_article_taxonomy_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_taxonomy
    ADD CONSTRAINT fk_article_taxonomy_article FOREIGN KEY (article_id, article_type) REFERENCES content.article(id, article_type) ON DELETE CASCADE;


--
-- Name: article_taxonomy fk_article_taxonomy_dimension; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_taxonomy
    ADD CONSTRAINT fk_article_taxonomy_dimension FOREIGN KEY (dimension_id, article_type) REFERENCES content.taxonomy_dimension(id, article_type) ON DELETE RESTRICT;


--
-- Name: article_taxonomy fk_article_taxonomy_term; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_taxonomy
    ADD CONSTRAINT fk_article_taxonomy_term FOREIGN KEY (term_id, dimension_id) REFERENCES content.taxonomy_term(id, dimension_id) ON DELETE RESTRICT;


--
-- Name: article_view_dedup fk_article_view_dedup_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_view_dedup
    ADD CONSTRAINT fk_article_view_dedup_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article fk_content_article_author; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article
    ADD CONSTRAINT fk_content_article_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: media_asset fk_content_media_asset_owner; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset
    ADD CONSTRAINT fk_content_media_asset_owner FOREIGN KEY (owner_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: gallery_article fk_gallery_article_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_article
    ADD CONSTRAINT fk_gallery_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: gallery_image fk_gallery_image_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_image
    ADD CONSTRAINT fk_gallery_image_article FOREIGN KEY (article_id) REFERENCES content.gallery_article(article_id) ON DELETE CASCADE;


--
-- Name: gallery_image fk_gallery_image_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_image
    ADD CONSTRAINT fk_gallery_image_asset FOREIGN KEY (image_asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: gallery_image fk_gallery_thumbnail_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.gallery_image
    ADD CONSTRAINT fk_gallery_thumbnail_asset FOREIGN KEY (thumbnail_asset_id) REFERENCES content.media_asset(id) ON DELETE SET NULL;


--
-- Name: game_article fk_game_article_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_article
    ADD CONSTRAINT fk_game_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: game_package fk_game_package_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT fk_game_package_article FOREIGN KEY (article_id) REFERENCES content.game_article(article_id) ON DELETE CASCADE;


--
-- Name: game_package fk_game_package_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT fk_game_package_asset FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: literature_article fk_literature_article_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_article
    ADD CONSTRAINT fk_literature_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: media_upload_session fk_media_upload_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT fk_media_upload_asset FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: media_upload_session fk_media_upload_owner; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT fk_media_upload_owner FOREIGN KEY (owner_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: media_upload_part fk_media_upload_part_session; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_part
    ADD CONSTRAINT fk_media_upload_part_session FOREIGN KEY (session_id) REFERENCES content.media_upload_session(session_id) ON DELETE CASCADE;


--
-- Name: music_article fk_music_article_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_article
    ADD CONSTRAINT fk_music_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: music_lyrics fk_music_lyrics_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_lyrics
    ADD CONSTRAINT fk_music_lyrics_asset FOREIGN KEY (source_asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: music_lyrics fk_music_lyrics_track; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_lyrics
    ADD CONSTRAINT fk_music_lyrics_track FOREIGN KEY (track_id) REFERENCES content.music_track(id) ON DELETE CASCADE;


--
-- Name: music_track fk_music_track_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_track
    ADD CONSTRAINT fk_music_track_article FOREIGN KEY (article_id) REFERENCES content.music_article(article_id) ON DELETE CASCADE;


--
-- Name: music_track fk_music_track_audio_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_track
    ADD CONSTRAINT fk_music_track_audio_asset FOREIGN KEY (audio_asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: music_track fk_music_track_cover_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.music_track
    ADD CONSTRAINT fk_music_track_cover_asset FOREIGN KEY (cover_asset_id) REFERENCES content.media_asset(id) ON DELETE SET NULL;


--
-- Name: taxonomy_term fk_taxonomy_term_dimension; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT fk_taxonomy_term_dimension FOREIGN KEY (dimension_id) REFERENCES content.taxonomy_dimension(id) ON DELETE RESTRICT;


--
-- Name: taxonomy_term fk_taxonomy_term_parent; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT fk_taxonomy_term_parent FOREIGN KEY (parent_id, dimension_id) REFERENCES content.taxonomy_term(id, dimension_id) ON DELETE RESTRICT;


--
-- Name: video_article fk_video_article_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_article
    ADD CONSTRAINT fk_video_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: video_episode fk_video_episode_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_episode
    ADD CONSTRAINT fk_video_episode_article FOREIGN KEY (article_id) REFERENCES content.video_article(article_id) ON DELETE CASCADE;


--
-- Name: video_episode fk_video_episode_poster_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_episode
    ADD CONSTRAINT fk_video_episode_poster_asset FOREIGN KEY (poster_asset_id) REFERENCES content.media_asset(id) ON DELETE SET NULL;


--
-- Name: video_episode fk_video_episode_video_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_episode
    ADD CONSTRAINT fk_video_episode_video_asset FOREIGN KEY (video_asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: video_subtitle fk_video_subtitle_asset; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_subtitle
    ADD CONSTRAINT fk_video_subtitle_asset FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: video_subtitle fk_video_subtitle_episode; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_subtitle
    ADD CONSTRAINT fk_video_subtitle_episode FOREIGN KEY (episode_id) REFERENCES content.video_episode(id) ON DELETE CASCADE;


--
-- Name: board board_category_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board
    ADD CONSTRAINT board_category_id_fkey FOREIGN KEY (category_id) REFERENCES forum.board_category(id) ON DELETE SET NULL;


--
-- Name: board_follow board_follow_board_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_follow
    ADD CONSTRAINT board_follow_board_id_fkey FOREIGN KEY (board_id) REFERENCES forum.board(id);


--
-- Name: board_moderator fk_board_moderator_board; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_moderator
    ADD CONSTRAINT fk_board_moderator_board FOREIGN KEY (board_id) REFERENCES forum.board(id) ON DELETE CASCADE;


--
-- Name: moderator_application moderator_application_board_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.moderator_application
    ADD CONSTRAINT moderator_application_board_id_fkey FOREIGN KEY (board_id) REFERENCES forum.board(id) ON DELETE CASCADE;


--
-- Name: poll_option poll_option_poll_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_option
    ADD CONSTRAINT poll_option_poll_id_fkey FOREIGN KEY (poll_id) REFERENCES forum.poll(id);


--
-- Name: poll poll_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll
    ADD CONSTRAINT poll_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id);


--
-- Name: poll_vote poll_vote_option_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_vote
    ADD CONSTRAINT poll_vote_option_id_fkey FOREIGN KEY (option_id) REFERENCES forum.poll_option(id);


--
-- Name: poll_vote poll_vote_poll_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_vote
    ADD CONSTRAINT poll_vote_poll_id_fkey FOREIGN KEY (poll_id) REFERENCES forum.poll(id);


--
-- Name: reply reply_parent_reply_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply
    ADD CONSTRAINT reply_parent_reply_id_fkey FOREIGN KEY (parent_reply_id) REFERENCES forum.reply(id);


--
-- Name: reply_reaction reply_reaction_reply_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply_reaction
    ADD CONSTRAINT reply_reaction_reply_id_fkey FOREIGN KEY (reply_id) REFERENCES forum.reply(id);


--
-- Name: reply reply_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply
    ADD CONSTRAINT reply_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id);


--
-- Name: topic topic_accepted_reply_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic
    ADD CONSTRAINT topic_accepted_reply_id_fkey FOREIGN KEY (accepted_reply_id) REFERENCES forum.reply(id);


--
-- Name: topic topic_board_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic
    ADD CONSTRAINT topic_board_id_fkey FOREIGN KEY (board_id) REFERENCES forum.board(id);


--
-- Name: topic_favorite topic_favorite_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_favorite
    ADD CONSTRAINT topic_favorite_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id);


--
-- Name: topic_score topic_score_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_score
    ADD CONSTRAINT topic_score_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id) ON DELETE CASCADE;


--
-- Name: topic_tag topic_tag_tag_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_tag
    ADD CONSTRAINT topic_tag_tag_id_fkey FOREIGN KEY (tag_id) REFERENCES forum.tag(id);


--
-- Name: topic_tag topic_tag_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_tag
    ADD CONSTRAINT topic_tag_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id);


--
-- Name: experience_entry fk_experience_entry_operator; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.experience_entry
    ADD CONSTRAINT fk_experience_entry_operator FOREIGN KEY (operator_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: experience_entry fk_experience_entry_user; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.experience_entry
    ADD CONSTRAINT fk_experience_entry_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: reward_fact fk_reward_fact_operator; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.reward_fact
    ADD CONSTRAINT fk_reward_fact_operator FOREIGN KEY (operator_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: reward_fact fk_reward_fact_user; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.reward_fact
    ADD CONSTRAINT fk_reward_fact_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: sign_in_record fk_tb_user_signin_record_user; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_record
    ADD CONSTRAINT fk_tb_user_signin_record_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: sign_in_state fk_tb_user_signin_user; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.sign_in_state
    ADD CONSTRAINT fk_tb_user_signin_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: user_growth_account fk_user_growth_account_user; Type: FK CONSTRAINT; Schema: growth; Owner: -
--

ALTER TABLE ONLY growth.user_growth_account
    ADD CONSTRAINT fk_user_growth_account_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: auth_session fk_auth_session_replaced_by; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.auth_session
    ADD CONSTRAINT fk_auth_session_replaced_by FOREIGN KEY (replaced_by_id) REFERENCES identity.auth_session(id) ON DELETE SET NULL;


--
-- Name: auth_session fk_auth_session_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.auth_session
    ADD CONSTRAINT fk_auth_session_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: content_access_pass fk_content_access_pass_granted_by; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass
    ADD CONSTRAINT fk_content_access_pass_granted_by FOREIGN KEY (granted_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: content_access_pass fk_content_access_pass_revoked_by; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass
    ADD CONSTRAINT fk_content_access_pass_revoked_by FOREIGN KEY (revoked_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: content_access_pass fk_content_access_pass_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass
    ADD CONSTRAINT fk_content_access_pass_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: external_account fk_external_account_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.external_account
    ADD CONSTRAINT fk_external_account_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: user_follow fk_user_follow_follower; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_follow
    ADD CONSTRAINT fk_user_follow_follower FOREIGN KEY (follower_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: user_follow fk_user_follow_following; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_follow
    ADD CONSTRAINT fk_user_follow_following FOREIGN KEY (following_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: article_reaction fk_article_reaction_article; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.article_reaction
    ADD CONSTRAINT fk_article_reaction_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: comment fk_comment_article; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment
    ADD CONSTRAINT fk_comment_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: comment fk_comment_parent; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment
    ADD CONSTRAINT fk_comment_parent FOREIGN KEY (parent_id) REFERENCES interaction.comment(id) ON DELETE CASCADE;


--
-- Name: comment_reaction fk_comment_reaction_comment; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment_reaction
    ADD CONSTRAINT fk_comment_reaction_comment FOREIGN KEY (comment_id) REFERENCES interaction.comment(id) ON DELETE CASCADE;


--
-- Name: article_reaction fk_interaction_article_reaction_user; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.article_reaction
    ADD CONSTRAINT fk_interaction_article_reaction_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: comment_reaction fk_interaction_comment_reaction_user; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment_reaction
    ADD CONSTRAINT fk_interaction_comment_reaction_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: comment fk_interaction_comment_reply_user; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment
    ADD CONSTRAINT fk_interaction_comment_reply_user FOREIGN KEY (reply_to_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: comment fk_interaction_comment_user; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment
    ADD CONSTRAINT fk_interaction_comment_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: user_wallet fk_user_wallet_user; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.user_wallet
    ADD CONSTRAINT fk_user_wallet_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: wallet_entry fk_wallet_entry_operator; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.wallet_entry
    ADD CONSTRAINT fk_wallet_entry_operator FOREIGN KEY (operator_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: wallet_entry fk_wallet_entry_user; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.wallet_entry
    ADD CONSTRAINT fk_wallet_entry_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: chat_message fk_chat_message_receiver; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_message
    ADD CONSTRAINT fk_chat_message_receiver FOREIGN KEY (receiver_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: chat_message fk_chat_message_sender; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_message
    ADD CONSTRAINT fk_chat_message_sender FOREIGN KEY (sender_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: danmaku fk_danmaku_episode; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.danmaku
    ADD CONSTRAINT fk_danmaku_episode FOREIGN KEY (episode_id) REFERENCES content.video_episode(id) ON DELETE CASCADE;


--
-- Name: danmaku fk_message_danmaku_user; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.danmaku
    ADD CONSTRAINT fk_message_danmaku_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: theme fk_theme_author; Type: FK CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.theme
    ADD CONSTRAINT fk_theme_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: theme fk_theme_parent; Type: FK CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.theme
    ADD CONSTRAINT fk_theme_parent FOREIGN KEY (fork_from_id) REFERENCES system.theme(id) ON DELETE SET NULL;


--
-- PostgreSQL database dump complete
--


