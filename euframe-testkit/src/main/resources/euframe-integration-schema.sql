--
-- EUFrame 集成测试用的 schema 快照（结构 + 迁移播下的种子行）。
--
-- 由 IntegrationSchemaSnapshotTest 从空库跑完全部 Flyway 迁移后导出，不是从 dev 库导的。
-- **加了迁移就要重新生成这个文件**，否则集成测试会报 relation/column does not exist，
-- 或者缺少像 system.cache_revision 这样的启动必需行。
--
-- 重新生成：
--   mvn test -pl euframe-server -am -Dtest=IntegrationSchemaSnapshotTest -Deuframe.regen.snapshot=true
--
-- 不要手工编辑本文件，也不要手工追加迁移片段——那正是它曾经丢掉种子行的原因。
--

--
-- PostgreSQL database dump
--


-- Dumped from database version 19.0 (Debian 19.0-2.pgdg13+1)
-- Dumped by pg_dump version 19.0 (Debian 19.0-2.pgdg13+1)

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
-- Name: commerce; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA commerce;


--
-- Name: content; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA content;


--
-- Name: decoration; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA decoration;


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
-- Name: recommendation; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA recommendation;


--
-- Name: system; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA system;


--
-- Name: theme; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA theme;


--
-- Name: pg_trgm; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;


--
-- Name: EXTENSION pg_trgm; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION pg_trgm IS 'text similarity measurement and index searching based on trigrams';


--
-- Name: apply_product_storefront_metrics_delta(bigint, bigint, bigint, bigint, bigint); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.apply_product_storefront_metrics_delta(p_product_id bigint, p_sold_delta bigint, p_favorite_delta bigint, p_review_count_delta bigint, p_score_sum_delta bigint) RETURNS void
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF p_product_id IS NULL THEN
        RETURN;
    END IF;
    IF p_sold_delta = 0
       AND p_favorite_delta = 0
       AND p_review_count_delta = 0
       AND p_score_sum_delta = 0 THEN
        RETURN;
    END IF;

    IF p_sold_delta <= 0
       AND p_favorite_delta <= 0
       AND p_review_count_delta <= 0
       AND p_score_sum_delta <= 0 THEN
        UPDATE commerce.product_storefront_metrics
        SET sold_qty = GREATEST(0, sold_qty + p_sold_delta),
            favorite_count = GREATEST(0, favorite_count + p_favorite_delta),
            visible_review_count = GREATEST(0, visible_review_count + p_review_count_delta),
            visible_score_sum = CASE
                WHEN GREATEST(0, visible_review_count + p_review_count_delta) = 0 THEN 0
                ELSE GREATEST(0, visible_score_sum + p_score_sum_delta)
            END,
            avg_score = CASE
                WHEN GREATEST(0, visible_review_count + p_review_count_delta) > 0
                    THEN GREATEST(0, visible_score_sum + p_score_sum_delta)::numeric
                         / GREATEST(0, visible_review_count + p_review_count_delta)
                ELSE NULL
            END,
            updated_at = CURRENT_TIMESTAMP
        WHERE product_id = p_product_id;
        RETURN;
    END IF;

    INSERT INTO commerce.product_storefront_metrics (
        product_id,
        sold_qty,
        favorite_count,
        visible_review_count,
        visible_score_sum,
        avg_score,
        updated_at
    )
    VALUES (
        p_product_id,
        GREATEST(0, p_sold_delta),
        GREATEST(0, p_favorite_delta),
        GREATEST(0, p_review_count_delta),
        CASE
            WHEN GREATEST(0, p_review_count_delta) = 0 THEN 0
            ELSE GREATEST(0, p_score_sum_delta)
        END,
        CASE
            WHEN GREATEST(0, p_review_count_delta) > 0
                THEN GREATEST(0, p_score_sum_delta)::numeric / GREATEST(0, p_review_count_delta)
            ELSE NULL
        END,
        CURRENT_TIMESTAMP
    )
    ON CONFLICT (product_id) DO UPDATE SET
        sold_qty = GREATEST(0, commerce.product_storefront_metrics.sold_qty + p_sold_delta),
        favorite_count = GREATEST(0, commerce.product_storefront_metrics.favorite_count + p_favorite_delta),
        visible_review_count = GREATEST(0, commerce.product_storefront_metrics.visible_review_count + p_review_count_delta),
        visible_score_sum = CASE
            WHEN GREATEST(0, commerce.product_storefront_metrics.visible_review_count + p_review_count_delta) = 0 THEN 0
            ELSE GREATEST(0, commerce.product_storefront_metrics.visible_score_sum + p_score_sum_delta)
        END,
        avg_score = CASE
            WHEN GREATEST(0, commerce.product_storefront_metrics.visible_review_count + p_review_count_delta) > 0
                THEN GREATEST(0, commerce.product_storefront_metrics.visible_score_sum + p_score_sum_delta)::numeric
                     / GREATEST(0, commerce.product_storefront_metrics.visible_review_count + p_review_count_delta)
            ELSE NULL
        END,
        updated_at = CURRENT_TIMESTAMP;
END;
$$;


--
-- Name: refresh_product_storefront_price_metrics(bigint); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.refresh_product_storefront_price_metrics(p_product_id bigint) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_min_cash   numeric(19,2);
    v_min_points bigint;
BEGIN
    IF p_product_id IS NULL THEN
        RETURN;
    END IF;

    SELECT MIN(s.price_amount), MIN(s.price_points)
    INTO v_min_cash, v_min_points
    FROM commerce.product_sku s
    WHERE s.product_id = p_product_id
      AND s.is_active = true;

    IF v_min_cash IS NULL AND v_min_points IS NULL THEN
        UPDATE commerce.product_storefront_metrics
        SET min_cash_price = NULL,
            min_points_price = NULL,
            updated_at = CURRENT_TIMESTAMP
        WHERE product_id = p_product_id;
        RETURN;
    END IF;

    INSERT INTO commerce.product_storefront_metrics (
        product_id,
        min_cash_price,
        min_points_price,
        updated_at
    )
    SELECT
        p.id,
        v_min_cash,
        v_min_points,
        CURRENT_TIMESTAMP
    FROM commerce.product p
    WHERE p.id = p_product_id
    ON CONFLICT (product_id) DO UPDATE SET
        min_cash_price = EXCLUDED.min_cash_price,
        min_points_price = EXCLUDED.min_points_price,
        updated_at = EXCLUDED.updated_at;
END;
$$;


--
-- Name: trg_sync_metrics_on_order_line(); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.trg_sync_metrics_on_order_line() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_old_counted boolean := false;
    v_new_counted boolean := false;
    v_delta       bigint;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.product_id IS NULL THEN
            RETURN NULL;
        END IF;
        SELECT o.status IN ('PAID', 'SHIPPED', 'FULFILLED')
        INTO v_new_counted
        FROM commerce.shop_order o
        WHERE o.id = NEW.order_id;
        IF COALESCE(v_new_counted, false) THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                NEW.product_id, NEW.quantity::bigint, 0, 0, 0
            );
        END IF;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        IF OLD.product_id IS NULL THEN
            RETURN NULL;
        END IF;
        SELECT o.status IN ('PAID', 'SHIPPED', 'FULFILLED')
        INTO v_old_counted
        FROM commerce.shop_order o
        WHERE o.id = OLD.order_id;
        IF COALESCE(v_old_counted, false) THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                OLD.product_id, -OLD.quantity::bigint, 0, 0, 0
            );
        END IF;
        RETURN NULL;
    END IF;

    IF OLD.order_id = NEW.order_id
       AND OLD.product_id IS NOT DISTINCT FROM NEW.product_id
       AND OLD.quantity = NEW.quantity THEN
        RETURN NULL;
    END IF;

    SELECT COALESCE(o.status IN ('PAID', 'SHIPPED', 'FULFILLED'), false)
    INTO v_old_counted
    FROM commerce.shop_order o
    WHERE o.id = OLD.order_id;

    IF NEW.order_id = OLD.order_id THEN
        v_new_counted := v_old_counted;
    ELSE
        SELECT COALESCE(o.status IN ('PAID', 'SHIPPED', 'FULFILLED'), false)
        INTO v_new_counted
        FROM commerce.shop_order o
        WHERE o.id = NEW.order_id;
    END IF;

    IF OLD.product_id IS NOT DISTINCT FROM NEW.product_id THEN
        IF NEW.product_id IS NOT NULL THEN
            v_delta := (CASE WHEN v_new_counted THEN NEW.quantity::bigint ELSE 0 END)
                     - (CASE WHEN v_old_counted THEN OLD.quantity::bigint ELSE 0 END);
            IF v_delta <> 0 THEN
                PERFORM commerce.apply_product_storefront_metrics_delta(
                    NEW.product_id, v_delta, 0, 0, 0
                );
            END IF;
        END IF;
        RETURN NULL;
    END IF;

    IF OLD.product_id IS NOT NULL AND NEW.product_id IS NOT NULL THEN
        IF OLD.product_id < NEW.product_id THEN
            IF v_old_counted THEN
                PERFORM commerce.apply_product_storefront_metrics_delta(
                    OLD.product_id, -OLD.quantity::bigint, 0, 0, 0
                );
            END IF;
            IF v_new_counted THEN
                PERFORM commerce.apply_product_storefront_metrics_delta(
                    NEW.product_id, NEW.quantity::bigint, 0, 0, 0
                );
            END IF;
        ELSE
            IF v_new_counted THEN
                PERFORM commerce.apply_product_storefront_metrics_delta(
                    NEW.product_id, NEW.quantity::bigint, 0, 0, 0
                );
            END IF;
            IF v_old_counted THEN
                PERFORM commerce.apply_product_storefront_metrics_delta(
                    OLD.product_id, -OLD.quantity::bigint, 0, 0, 0
                );
            END IF;
        END IF;
    ELSIF OLD.product_id IS NOT NULL AND v_old_counted THEN
        PERFORM commerce.apply_product_storefront_metrics_delta(
            OLD.product_id, -OLD.quantity::bigint, 0, 0, 0
        );
    ELSIF NEW.product_id IS NOT NULL AND v_new_counted THEN
        PERFORM commerce.apply_product_storefront_metrics_delta(
            NEW.product_id, NEW.quantity::bigint, 0, 0, 0
        );
    END IF;

    RETURN NULL;
END;
$$;


--
-- Name: trg_sync_metrics_on_product_evaluation(); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.trg_sync_metrics_on_product_evaluation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_was_visible boolean;
    v_is_visible  boolean;
    v_count_delta bigint;
    v_score_delta bigint;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.hidden_at IS NULL THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                NEW.product_id, 0, 0, 1, NEW.score::bigint
            );
        END IF;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        IF OLD.hidden_at IS NULL THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                OLD.product_id, 0, 0, -1, -OLD.score::bigint
            );
        END IF;
        RETURN NULL;
    END IF;

    v_was_visible := OLD.hidden_at IS NULL;
    v_is_visible := NEW.hidden_at IS NULL;

    IF OLD.product_id = NEW.product_id THEN
        v_count_delta := (CASE WHEN v_is_visible THEN 1 ELSE 0 END)
                       - (CASE WHEN v_was_visible THEN 1 ELSE 0 END);
        v_score_delta := (CASE WHEN v_is_visible THEN NEW.score::bigint ELSE 0 END)
                       - (CASE WHEN v_was_visible THEN OLD.score::bigint ELSE 0 END);
        IF v_count_delta <> 0 OR v_score_delta <> 0 THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                NEW.product_id, 0, 0, v_count_delta, v_score_delta
            );
        END IF;
        RETURN NULL;
    END IF;

    IF OLD.product_id < NEW.product_id THEN
        IF v_was_visible THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                OLD.product_id, 0, 0, -1, -OLD.score::bigint
            );
        END IF;
        IF v_is_visible THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                NEW.product_id, 0, 0, 1, NEW.score::bigint
            );
        END IF;
    ELSE
        IF v_is_visible THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                NEW.product_id, 0, 0, 1, NEW.score::bigint
            );
        END IF;
        IF v_was_visible THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(
                OLD.product_id, 0, 0, -1, -OLD.score::bigint
            );
        END IF;
    END IF;

    RETURN NULL;
END;
$$;


--
-- Name: trg_sync_metrics_on_product_favorite(); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.trg_sync_metrics_on_product_favorite() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM commerce.apply_product_storefront_metrics_delta(NEW.product_id, 0, 1, 0, 0);
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        PERFORM commerce.apply_product_storefront_metrics_delta(OLD.product_id, 0, -1, 0, 0);
        RETURN NULL;
    END IF;

    IF OLD.product_id IS DISTINCT FROM NEW.product_id THEN
        IF OLD.product_id < NEW.product_id THEN
            PERFORM commerce.apply_product_storefront_metrics_delta(OLD.product_id, 0, -1, 0, 0);
            PERFORM commerce.apply_product_storefront_metrics_delta(NEW.product_id, 0, 1, 0, 0);
        ELSE
            PERFORM commerce.apply_product_storefront_metrics_delta(NEW.product_id, 0, 1, 0, 0);
            PERFORM commerce.apply_product_storefront_metrics_delta(OLD.product_id, 0, -1, 0, 0);
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: trg_sync_metrics_on_product_sku(); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.trg_sync_metrics_on_product_sku() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.is_active THEN
            PERFORM commerce.refresh_product_storefront_price_metrics(NEW.product_id);
        END IF;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        IF OLD.is_active THEN
            PERFORM commerce.refresh_product_storefront_price_metrics(OLD.product_id);
        END IF;
        RETURN NULL;
    END IF;

    IF OLD.product_id IS NOT DISTINCT FROM NEW.product_id THEN
        IF NOT OLD.is_active AND NOT NEW.is_active THEN
            RETURN NULL;
        END IF;
        IF OLD.is_active = NEW.is_active
           AND OLD.price_amount IS NOT DISTINCT FROM NEW.price_amount
           AND OLD.price_points IS NOT DISTINCT FROM NEW.price_points THEN
            RETURN NULL;
        END IF;
        PERFORM commerce.refresh_product_storefront_price_metrics(NEW.product_id);
        RETURN NULL;
    END IF;

    IF OLD.product_id < NEW.product_id THEN
        IF OLD.is_active THEN
            PERFORM commerce.refresh_product_storefront_price_metrics(OLD.product_id);
        END IF;
        IF NEW.is_active THEN
            PERFORM commerce.refresh_product_storefront_price_metrics(NEW.product_id);
        END IF;
    ELSE
        IF NEW.is_active THEN
            PERFORM commerce.refresh_product_storefront_price_metrics(NEW.product_id);
        END IF;
        IF OLD.is_active THEN
            PERFORM commerce.refresh_product_storefront_price_metrics(OLD.product_id);
        END IF;
    END IF;

    RETURN NULL;
END;
$$;


--
-- Name: trg_sync_metrics_on_shop_order(); Type: FUNCTION; Schema: commerce; Owner: -
--

CREATE FUNCTION commerce.trg_sync_metrics_on_shop_order() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_was_counted boolean;
    v_is_counted  boolean;
    v_sign        bigint;
    v_row         record;
BEGIN
    IF TG_OP = 'INSERT' THEN
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        IF OLD.status IN ('PAID', 'SHIPPED', 'FULFILLED') THEN
            FOR v_row IN
                SELECT ol.product_id, SUM(ol.quantity)::bigint AS qty
                FROM commerce.order_line ol
                WHERE ol.order_id = OLD.id
                  AND ol.product_id IS NOT NULL
                GROUP BY ol.product_id
                ORDER BY ol.product_id ASC
            LOOP
                PERFORM commerce.apply_product_storefront_metrics_delta(
                    v_row.product_id, -v_row.qty, 0, 0, 0
                );
            END LOOP;
        END IF;
        RETURN OLD;
    END IF;

    v_was_counted := OLD.status IN ('PAID', 'SHIPPED', 'FULFILLED');
    v_is_counted := NEW.status IN ('PAID', 'SHIPPED', 'FULFILLED');
    IF v_was_counted = v_is_counted THEN
        RETURN NULL;
    END IF;

    v_sign := CASE WHEN v_is_counted THEN 1 ELSE -1 END;
    FOR v_row IN
        SELECT ol.product_id, SUM(ol.quantity)::bigint AS qty
        FROM commerce.order_line ol
        WHERE ol.order_id = NEW.id
          AND ol.product_id IS NOT NULL
        GROUP BY ol.product_id
        ORDER BY ol.product_id ASC
    LOOP
        PERFORM commerce.apply_product_storefront_metrics_delta(
            v_row.product_id, v_sign * v_row.qty, 0, 0, 0
        );
    END LOOP;
    RETURN NULL;
END;
$$;


--
-- Name: bare_title(text); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.bare_title(title text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
    AS $$
    SELECT btrim(regexp_replace(title, '【[^】]*】', ' ', 'g'))
$$;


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
-- Name: enforce_taxonomy_term_hierarchy(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.enforce_taxonomy_term_hierarchy() RETURNS trigger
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

    IF TG_OP = 'UPDATE' AND NEW.id IS NOT NULL THEN
        PERFORM 1
        FROM content.taxonomy_term
        WHERE id = NEW.id
        FOR UPDATE;
    END IF;

    SELECT parent_id
    INTO target_parent_of_parent
    FROM content.taxonomy_term
    WHERE id = NEW.parent_id
      AND article_type = NEW.article_type
    FOR UPDATE;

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


--
-- Name: enqueue_media_upload_cleanup(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.enqueue_media_upload_cleanup() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.status IN ('FAILED','EXPIRED','ABORTED') AND OLD.status IS DISTINCT FROM NEW.status THEN
        INSERT INTO content.media_upload_work(session_id,action,available_at,cleanup_until)
        VALUES(NEW.session_id,'CLEANUP',CURRENT_TIMESTAMP + interval '3 minutes',CURRENT_TIMESTAMP + interval '1 day')
        ON CONFLICT(session_id) DO UPDATE SET action='CLEANUP',token=NULL,lease_until=NULL,
            cleanup_until=CURRENT_TIMESTAMP + interval '1 day',
            available_at=GREATEST(CURRENT_TIMESTAMP + interval '3 minutes',COALESCE(content.media_upload_work.lease_until,CURRENT_TIMESTAMP)),
            updated_at=CURRENT_TIMESTAMP;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_live_media_reference(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.guard_live_media_reference() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE asset_status text;
BEGIN
    SELECT status INTO asset_status FROM content.media_asset WHERE id = NEW.asset_id FOR SHARE;
    IF asset_status = 'DELETED' THEN
        RAISE EXCEPTION 'A deleted file cannot be referenced' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_deleted';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_media_asset_deletion(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.guard_media_asset_deletion() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.document_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_description_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_media_asset WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.after_sale_event_evidence WHERE media_asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM message.chat_message WHERE media_asset_id = OLD.id AND recalled_at IS NULL)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: revision_media_asset_ids(jsonb); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.revision_media_asset_ids(document jsonb) RETURNS TABLE(asset_id bigint)
    LANGUAGE sql IMMUTABLE
    AS $_$
    WITH RECURSIVE fields(name, value) AS (
        SELECT NULL::text, document
        UNION ALL
        SELECT child.key, child.value FROM fields
        CROSS JOIN LATERAL (
            SELECT key, value FROM jsonb_each(CASE WHEN jsonb_typeof(fields.value) = 'object' THEN fields.value ELSE '{}'::jsonb END)
            UNION ALL
            SELECT NULL::text, value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(fields.value) = 'array' THEN fields.value ELSE '[]'::jsonb END)
        ) child
    ), tokens(token) AS (
        SELECT value #>> '{}' FROM fields WHERE name ~ '[Aa]ssetId$'
        UNION
        SELECT match[1] FROM fields,
            LATERAL regexp_matches(value #>> '{}', '/api/v1/media/([1-9][0-9]{0,18})/', 'g') match
        WHERE name = 'bodyHtml'
    )
    SELECT DISTINCT token::bigint FROM tokens
    WHERE token ~ '^[1-9][0-9]{0,18}$' AND token::numeric <= 9223372036854775807;
$_$;


--
-- Name: site_media_asset_ids(text); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.site_media_asset_ids(document text) RETURNS TABLE(asset_id bigint)
    LANGUAGE sql IMMUTABLE
    AS $$
    SELECT DISTINCT matched[1]::bigint
    FROM regexp_matches(document, '/api/v1/media/([1-9][0-9]{0,18})/content', 'g') matched
    WHERE matched[1]::numeric <= 9223372036854775807;
$$;


--
-- Name: sync_legacy_article_credit(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_legacy_article_credit() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    source_name text;
    source_role text;
    raw_name text;
    owner_id bigint;
BEGIN
    IF TG_TABLE_NAME = 'music_article' THEN
        source_name := 'ALBUM_ARTIST';
        source_role := 'OTHER';
        IF TG_OP <> 'DELETE' THEN raw_name := NEW.album_artist; END IF;
    ELSE
        source_name := 'GAME_DEVELOPER';
        source_role := 'DEVELOPER';
        IF TG_OP <> 'DELETE' THEN raw_name := NEW.developer; END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN owner_id := OLD.article_id;
    ELSE owner_id := NEW.article_id; END IF;
    IF length(btrim(regexp_replace(coalesce(raw_name, ''), '\s+', ' ', 'g'))) = 0 THEN
        DELETE FROM content.article_credit WHERE article_id = owner_id AND source_field = source_name;
    ELSE
        INSERT INTO content.article_credit (article_id, credited_name, role, source_field)
        VALUES (owner_id, raw_name, source_role, source_name)
        ON CONFLICT (article_id, source_field) WHERE source_field <> 'MANUAL'
        DO UPDATE SET credited_name = EXCLUDED.credited_name, updated_at = CURRENT_TIMESTAMP
        WHERE content.article_credit.credited_name IS DISTINCT FROM EXCLUDED.credited_name;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: sync_legacy_track_credit(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_legacy_track_credit() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF length(btrim(regexp_replace(coalesce(NEW.artist, ''), '\s+', ' ', 'g'))) = 0 THEN
        DELETE FROM content.track_credit WHERE track_id = NEW.id AND source_field = 'TRACK_ARTIST';
    ELSE
        INSERT INTO content.track_credit (track_id, credited_name, role, source_field)
        VALUES (NEW.id, NEW.artist, 'OTHER', 'TRACK_ARTIST')
        ON CONFLICT (track_id, source_field) WHERE source_field <> 'MANUAL'
        DO UPDATE SET credited_name = EXCLUDED.credited_name, updated_at = CURRENT_TIMESTAMP
        WHERE content.track_credit.credited_name IS DISTINCT FROM EXCLUDED.credited_name;
    END IF;
    RETURN NULL;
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
-- Name: sync_media_article_download(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_article_download() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media WHERE source_kind = 'ARTICLE_DOWNLOAD' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media(article_id,asset_id,role,source_kind,source_id,position)
        VALUES (NEW.article_id,NEW.asset_id,'DOWNLOAD','ARTICLE_DOWNLOAD',NEW.id,NEW.position);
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
-- Name: sync_media_literature_chapter_image(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_media_literature_chapter_image() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'LITERATURE_CHAPTER_IMAGE' AND source_id = OLD.chapter_id AND asset_id = OLD.asset_id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (article_id, asset_id, role, source_kind, source_id, position)
        SELECT chapter.article_id, NEW.asset_id, 'BODY_IMAGE', 'LITERATURE_CHAPTER_IMAGE', NEW.chapter_id, NEW.position
        FROM content.literature_chapter chapter
        WHERE chapter.id = NEW.chapter_id;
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
-- Name: sync_revision_media(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_revision_media() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    DELETE FROM content.article_revision_media WHERE article_id = NEW.article_id;
    INSERT INTO content.article_revision_media(article_id, asset_id)
        SELECT NEW.article_id, asset_id FROM content.revision_media_asset_ids(NEW.content) ORDER BY asset_id;
    RETURN NULL;
END;
$$;


--
-- Name: sync_site_media_reference(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.sync_site_media_reference() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    source_type text := TG_TABLE_SCHEMA || '.' || TG_TABLE_NAME;
    document jsonb;
    selected jsonb := '{}'::jsonb;
    field_index integer;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.site_media_reference
        WHERE source_kind = source_type AND source_id = to_jsonb(OLD) ->> TG_ARGV[0];
    END IF;
    IF TG_OP <> 'DELETE' THEN
        document := to_jsonb(NEW);
        FOR field_index IN 1..TG_NARGS - 1 LOOP
            selected := selected || jsonb_build_object(TG_ARGV[field_index], document -> TG_ARGV[field_index]);
        END LOOP;
        INSERT INTO content.site_media_reference(source_kind, source_id, asset_id)
        SELECT source_type, document ->> TG_ARGV[0], ids.asset_id
        FROM content.site_media_asset_ids(selected::text) ids
        JOIN content.media_asset asset ON asset.id = ids.asset_id ORDER BY ids.asset_id;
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


--
-- Name: trg_sync_tag_alias_count(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.trg_sync_tag_alias_count() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        UPDATE content.tag
        SET alias_count = alias_count + 1
        WHERE id = NEW.canonical_tag_id;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        UPDATE content.tag
        SET alias_count = GREATEST(0, alias_count - 1)
        WHERE id = OLD.canonical_tag_id;
        RETURN NULL;
    END IF;

    IF OLD.canonical_tag_id IS DISTINCT FROM NEW.canonical_tag_id THEN
        IF OLD.canonical_tag_id < NEW.canonical_tag_id THEN
            UPDATE content.tag
            SET alias_count = GREATEST(0, alias_count - 1)
            WHERE id = OLD.canonical_tag_id;
            UPDATE content.tag
            SET alias_count = alias_count + 1
            WHERE id = NEW.canonical_tag_id;
        ELSE
            UPDATE content.tag
            SET alias_count = alias_count + 1
            WHERE id = NEW.canonical_tag_id;
            UPDATE content.tag
            SET alias_count = GREATEST(0, alias_count - 1)
            WHERE id = OLD.canonical_tag_id;
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: trg_sync_tag_usage_count(); Type: FUNCTION; Schema: content; Owner: -
--

CREATE FUNCTION content.trg_sync_tag_usage_count() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        UPDATE content.tag
        SET usage_count = usage_count + 1
        WHERE id = NEW.tag_id;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        UPDATE content.tag
        SET usage_count = GREATEST(0, usage_count - 1)
        WHERE id = OLD.tag_id;
        RETURN NULL;
    END IF;

    IF OLD.tag_id IS DISTINCT FROM NEW.tag_id THEN
        IF OLD.tag_id < NEW.tag_id THEN
            UPDATE content.tag
            SET usage_count = GREATEST(0, usage_count - 1)
            WHERE id = OLD.tag_id;
            UPDATE content.tag
            SET usage_count = usage_count + 1
            WHERE id = NEW.tag_id;
        ELSE
            UPDATE content.tag
            SET usage_count = usage_count + 1
            WHERE id = NEW.tag_id;
            UPDATE content.tag
            SET usage_count = GREATEST(0, usage_count - 1)
            WHERE id = OLD.tag_id;
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: enforce_two_level_comment_thread(); Type: FUNCTION; Schema: interaction; Owner: -
--

CREATE FUNCTION interaction.enforce_two_level_comment_thread() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.parent_id IS NULL THEN
        RETURN NEW;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM interaction.comment parent
        WHERE parent.id = NEW.parent_id AND parent.parent_id IS NULL AND parent.article_id = NEW.article_id
    ) THEN
        RAISE EXCEPTION 'comment % must reply to a top-level comment of article %', NEW.id, NEW.article_id
            USING ERRCODE = 'check_violation';
    END IF;
    IF TG_OP = 'UPDATE' AND EXISTS (SELECT 1 FROM interaction.comment child WHERE child.parent_id = NEW.id) THEN
        RAISE EXCEPTION 'comment % has replies and must stay top-level', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;


--
-- Name: trg_sync_chat_conversation_summary(); Type: FUNCTION; Schema: message; Owner: -
--

CREATE FUNCTION message.trg_sync_chat_conversation_summary() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_first_user  bigint := LEAST(NEW.sender_id, NEW.receiver_id);
    v_second_user bigint := GREATEST(NEW.sender_id, NEW.receiver_id);
BEGIN
    INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id, hidden_at)
    VALUES (v_first_user, v_second_user, NEW.id, NULL)
    ON CONFLICT (user_id, peer_id) DO UPDATE
        SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id),
            hidden_at = CASE
                WHEN EXCLUDED.last_message_id > message.chat_conversation_summary.last_message_id THEN NULL
                ELSE message.chat_conversation_summary.hidden_at
            END;

    INSERT INTO message.chat_conversation_summary (user_id, peer_id, last_message_id, hidden_at)
    VALUES (v_second_user, v_first_user, NEW.id, NULL)
    ON CONFLICT (user_id, peer_id) DO UPDATE
        SET last_message_id = GREATEST(message.chat_conversation_summary.last_message_id, EXCLUDED.last_message_id),
            hidden_at = CASE
                WHEN EXCLUDED.last_message_id > message.chat_conversation_summary.last_message_id THEN NULL
                ELSE message.chat_conversation_summary.hidden_at
            END;

    RETURN NULL;
END;
$$;


--
-- Name: advance_cache_revision(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.advance_cache_revision() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE cache_key text;
BEGIN
    -- Fixed order for triggers that affect more than one namespace.
    FOREACH cache_key IN ARRAY TG_ARGV LOOP
        UPDATE system.cache_revision SET revision = revision + 1 WHERE cache_name = cache_key;
    END LOOP;
    RETURN NULL;
END;
$$;


--
-- Name: mark_search_dirty(character varying, bigint); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.mark_search_dirty(p_scope character varying, p_target_id bigint) RETURNS void
    LANGUAGE sql
    AS $$
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    VALUES (p_scope, p_target_id, nextval('system.search_index_dirty_seq'))
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
$$;


--
-- Name: trg_mark_aliased_tag_synonyms_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_aliased_tag_synonyms_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_tag_id bigint := COALESCE(NEW.id, OLD.id);
BEGIN
    IF EXISTS (
        SELECT 1
        FROM content.tag_alias ta
        WHERE ta.tag_id = v_tag_id
           OR ta.canonical_tag_id = v_tag_id
    ) THEN
        PERFORM system.mark_search_dirty('SYNONYMS', 0);
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_article_child_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_article_child_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM system.mark_search_dirty('ARTICLE', OLD.article_id);
    ELSIF TG_OP = 'UPDATE' AND OLD.article_id IS DISTINCT FROM NEW.article_id THEN
        PERFORM system.mark_search_dirty('ARTICLE', OLD.article_id);
        PERFORM system.mark_search_dirty('ARTICLE', NEW.article_id);
    ELSE
        PERFORM system.mark_search_dirty('ARTICLE', NEW.article_id);
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_article_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_article_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM system.mark_search_dirty('ARTICLE', COALESCE(NEW.id, OLD.id));
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_author_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_author_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_author_id bigint := COALESCE(NEW.id, OLD.id);
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'ARTICLE', a.id, nextval('system.search_index_dirty_seq')
    FROM content.article a
    WHERE a.author_id = v_author_id
      AND a.status = 'PUBLISHED'
      AND a.deleted_at IS NULL
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;

    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'FORUM_TOPIC', t.id, nextval('system.search_index_dirty_seq')
    FROM forum.topic t
    WHERE t.author_id = v_author_id
      AND t.status = 'PUBLISHED'
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_content_tag_renamed_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_content_tag_renamed_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'ARTICLE', at.article_id, nextval('system.search_index_dirty_seq')
    FROM content.article_tag at
    WHERE at.tag_id = NEW.id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_forum_board_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_forum_board_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'FORUM_TOPIC', t.id, nextval('system.search_index_dirty_seq')
    FROM forum.topic t
    WHERE t.board_id = NEW.id
      AND t.status = 'PUBLISHED'
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_forum_tag_renamed_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_forum_tag_renamed_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'FORUM_TOPIC', tt.topic_id, nextval('system.search_index_dirty_seq')
    FROM forum.topic_tag tt
    WHERE tt.tag_id = NEW.id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_forum_topic_child_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_forum_topic_child_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM system.mark_search_dirty('FORUM_TOPIC', OLD.topic_id);
    ELSIF TG_OP = 'UPDATE' AND OLD.topic_id IS DISTINCT FROM NEW.topic_id THEN
        PERFORM system.mark_search_dirty('FORUM_TOPIC', OLD.topic_id);
        PERFORM system.mark_search_dirty('FORUM_TOPIC', NEW.topic_id);
    ELSE
        PERFORM system.mark_search_dirty('FORUM_TOPIC', NEW.topic_id);
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_forum_topic_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_forum_topic_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM system.mark_search_dirty('FORUM_TOPIC', COALESCE(NEW.id, OLD.id));
    RETURN NULL;
END;
$$;


--
-- Name: trg_mark_tag_alias_search_dirty(); Type: FUNCTION; Schema: system; Owner: -
--

CREATE FUNCTION system.trg_mark_tag_alias_search_dirty() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_canonical_old bigint := CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN OLD.canonical_tag_id END;
    v_canonical_new bigint := CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN NEW.canonical_tag_id END;
    v_alias_old     bigint := CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN OLD.tag_id END;
    v_alias_new     bigint := CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN NEW.tag_id END;
BEGIN
    PERFORM system.mark_search_dirty('SYNONYMS', 0);
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT DISTINCT 'ARTICLE', at.article_id, nextval('system.search_index_dirty_seq')
    FROM content.article_tag at
    WHERE at.tag_id IN (v_canonical_old, v_canonical_new, v_alias_old, v_alias_new)
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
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
-- Name: additional_payment_receipt; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.additional_payment_receipt (
    payment_attempt_id bigint NOT NULL,
    channel_trade_no character varying(64) NOT NULL,
    received_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_additional_payment_receipt_trade_no CHECK ((length(btrim((channel_trade_no)::text)) > 0))
);


--
-- Name: additional_recharge_receipt; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.additional_recharge_receipt (
    wallet_recharge_id bigint NOT NULL,
    channel_trade_no character varying(64) NOT NULL,
    received_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_additional_recharge_receipt_trade_no CHECK ((length(btrim((channel_trade_no)::text)) > 0))
);


--
-- Name: after_sale; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.after_sale (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    type character varying(24) NOT NULL,
    status character varying(24) NOT NULL,
    reason character varying(500) NOT NULL,
    resolution_note character varying(500),
    due_at timestamp with time zone,
    return_receiver_name character varying(60),
    return_receiver_phone character varying(30),
    return_receiver_address character varying(320),
    return_carrier character varying(40),
    return_tracking_no character varying(60),
    return_shipped_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    closed_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_after_sale_awaiting_receiver CHECK ((((status)::text <> ALL ((ARRAY['AWAITING_RETURN'::character varying, 'RETURN_SHIPPED'::character varying])::text[])) OR (return_receiver_name IS NOT NULL))),
    CONSTRAINT ck_after_sale_closed CHECK ((((status)::text = ANY ((ARRAY['REFUNDED'::character varying, 'WITHDRAWN'::character varying, 'CLOSED'::character varying])::text[])) = (closed_at IS NOT NULL))),
    CONSTRAINT ck_after_sale_due CHECK ((((status)::text <> ALL ((ARRAY['REQUESTED'::character varying, 'REJECTED'::character varying, 'AWAITING_RETURN'::character varying, 'RETURN_SHIPPED'::character varying])::text[])) OR (due_at IS NOT NULL))),
    CONSTRAINT ck_after_sale_reason CHECK ((length(btrim((reason)::text)) > 0)),
    CONSTRAINT ck_after_sale_rejected CHECK ((((status)::text <> 'REJECTED'::text) OR ((resolution_note IS NOT NULL) AND (length(btrim((resolution_note)::text)) > 0)))),
    CONSTRAINT ck_after_sale_return_receiver CHECK ((((return_receiver_name IS NULL) AND (return_receiver_phone IS NULL) AND (return_receiver_address IS NULL)) OR (((type)::text = 'RETURN_AND_REFUND'::text) AND (return_receiver_name IS NOT NULL) AND (return_receiver_phone IS NOT NULL) AND (return_receiver_address IS NOT NULL)))),
    CONSTRAINT ck_after_sale_return_shipped CHECK ((((return_carrier IS NULL) AND (return_tracking_no IS NULL) AND (return_shipped_at IS NULL)) OR ((return_carrier IS NOT NULL) AND (return_tracking_no IS NOT NULL) AND (return_shipped_at IS NOT NULL) AND (length(btrim((return_carrier)::text)) > 0) AND (length(btrim((return_tracking_no)::text)) > 0)))),
    CONSTRAINT ck_after_sale_status CHECK (((status)::text = ANY ((ARRAY['REQUESTED'::character varying, 'REJECTED'::character varying, 'ESCALATED'::character varying, 'AWAITING_RETURN'::character varying, 'RETURN_SHIPPED'::character varying, 'REFUNDING'::character varying, 'REFUNDED'::character varying, 'WITHDRAWN'::character varying, 'CLOSED'::character varying])::text[]))),
    CONSTRAINT ck_after_sale_type CHECK (((type)::text = ANY ((ARRAY['REFUND_ONLY'::character varying, 'RETURN_AND_REFUND'::character varying])::text[])))
);


--
-- Name: TABLE after_sale; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.after_sale IS 'After-sale request on a paid order: whole-order refund, optionally with the goods returned first. At most one open request per order.';


--
-- Name: COLUMN after_sale.due_at; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.after_sale.due_at IS 'Deadline of the current step (merchant answer, buyer escalation, buyer return shipping, merchant return receipt); the timeout job advances overdue requests.';


--
-- Name: after_sale_event; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.after_sale_event (
    id bigint NOT NULL,
    after_sale_id bigint NOT NULL,
    from_status character varying(24),
    to_status character varying(24) NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_id bigint,
    note character varying(500),
    refund_progress character varying(16),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_after_sale_event_actor CHECK (((actor_type)::text = ANY ((ARRAY['BUYER'::character varying, 'MERCHANT'::character varying, 'ADMIN'::character varying, 'SYSTEM'::character varying])::text[]))),
    CONSTRAINT ck_after_sale_event_refund_progress CHECK ((((refund_progress IS NOT NULL) = ((NOT ((from_status)::text IS DISTINCT FROM 'REFUNDING'::text)) AND ((to_status)::text = 'REFUNDING'::text))) AND ((refund_progress IS NULL) OR ((refund_progress)::text = ANY ((ARRAY['RETRIED'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying])::text[])))))
);


--
-- Name: TABLE after_sale_event; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.after_sale_event IS 'After-sale audit trail: who moved the request from which status to which, and what they said. from_status NULL marks the request.';


--
-- Name: after_sale_event_evidence; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.after_sale_event_evidence (
    event_id bigint NOT NULL,
    media_asset_id bigint NOT NULL,
    sort_order smallint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_after_sale_event_evidence_sort_order CHECK (((sort_order >= 0) AND (sort_order < 6)))
);


--
-- Name: TABLE after_sale_event_evidence; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.after_sale_event_evidence IS 'Ordered private evidence image references attached to an after-sale timeline event (at most 6 per event).';


--
-- Name: after_sale_event_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.after_sale_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.after_sale_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: after_sale_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.after_sale ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.after_sale_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: cart_item; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.cart_item (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    sku_id bigint NOT NULL,
    quantity integer NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_cart_item_quantity CHECK (((quantity >= 1) AND (quantity <= 999)))
);


--
-- Name: TABLE cart_item; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.cart_item IS 'Buyer cart. No price/stock lock-in: checkout revalidates against the live catalog.';


--
-- Name: cart_item_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.cart_item ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.cart_item_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: checkout_receipt; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.checkout_receipt (
    buyer_id bigint NOT NULL,
    request_key character varying(80) NOT NULL,
    request_hash character varying(64),
    CONSTRAINT checkout_receipt_request_hash_check CHECK (((request_hash IS NULL) OR ((request_hash)::text ~ '^[0-9a-f]{64}$'::text)))
);


--
-- Name: merchant; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant (
    id bigint NOT NULL,
    owner_user_id bigint NOT NULL,
    display_name character varying(80) NOT NULL,
    summary character varying(300),
    logo_url character varying(500),
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    tier_code character varying(32) DEFAULT 'STANDARD'::character varying CONSTRAINT merchant_tier_code_not_null1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_name CHECK ((length(btrim((display_name)::text)) > 0)),
    CONSTRAINT ck_merchant_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'CLOSED'::character varying])::text[])))
);


--
-- Name: TABLE merchant; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant IS 'Merchant entity and its storefront. One per owner; multi-shop would add a child table rather than duplicate rows here.';


--
-- Name: COLUMN merchant.status; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.merchant.status IS 'SUSPENDED hides the storefront and blocks new orders but keeps existing obligations addressable; CLOSED is terminal.';


--
-- Name: merchant_application; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_application (
    id bigint NOT NULL,
    applicant_user_id bigint NOT NULL,
    shop_name character varying(80) NOT NULL,
    intended_products character varying(1000) NOT NULL,
    form_version integer DEFAULT 1 NOT NULL,
    extra_fields jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(24) DEFAULT 'PENDING'::character varying NOT NULL,
    reviewer_user_id bigint,
    review_note character varying(500),
    reviewed_at timestamp with time zone,
    merchant_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_application_extra_object CHECK ((jsonb_typeof(extra_fields) = 'object'::text)),
    CONSTRAINT ck_merchant_application_form_version CHECK ((form_version >= 1)),
    CONSTRAINT ck_merchant_application_merchant_link CHECK (((((status)::text = 'APPROVED'::text) AND (merchant_id IS NOT NULL)) OR (((status)::text <> 'APPROVED'::text) AND (merchant_id IS NULL)))),
    CONSTRAINT ck_merchant_application_products CHECK ((length(btrim((intended_products)::text)) > 0)),
    CONSTRAINT ck_merchant_application_reviewed CHECK (((((status)::text = ANY ((ARRAY['PENDING'::character varying, 'WITHDRAWN'::character varying])::text[])) AND (reviewed_at IS NULL) AND (reviewer_user_id IS NULL)) OR (((status)::text = ANY ((ARRAY['APPROVED'::character varying, 'REJECTED'::character varying])::text[])) AND (reviewed_at IS NOT NULL) AND (reviewer_user_id IS NOT NULL)))),
    CONSTRAINT ck_merchant_application_shop_name CHECK ((length(btrim((shop_name)::text)) > 0)),
    CONSTRAINT ck_merchant_application_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying])::text[])))
);


--
-- Name: TABLE merchant_application; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_application IS 'Human-reviewed merchant onboarding requests. Required fields are real columns; policy-driven additions live in extra_fields under a form_version.';


--
-- Name: COLUMN merchant_application.extra_fields; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.merchant_application.extra_fields IS 'Extension slot for materials added later (licence number, contact, ...). Interpret against form_version; never assume a fixed shape.';


--
-- Name: merchant_application_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.merchant_application ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.merchant_application_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: merchant_event; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_event (
    id bigint NOT NULL,
    merchant_id bigint NOT NULL,
    action character varying(24) NOT NULL,
    from_value character varying(32) NOT NULL,
    to_value character varying(32) NOT NULL,
    actor_user_id bigint NOT NULL,
    reason character varying(500),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_merchant_event_action CHECK (((action)::text = ANY ((ARRAY['SUSPEND'::character varying, 'REACTIVATE'::character varying, 'CLOSE'::character varying, 'CHANGE_TIER'::character varying])::text[]))),
    CONSTRAINT ck_merchant_event_changed CHECK (((from_value)::text <> (to_value)::text)),
    CONSTRAINT ck_merchant_event_reason CHECK ((((action)::text <> ALL ((ARRAY['SUSPEND'::character varying, 'CLOSE'::character varying])::text[])) OR ((reason IS NOT NULL) AND (length(btrim((reason)::text)) > 0)))),
    CONSTRAINT ck_merchant_event_status CHECK ((((action)::text = 'CHANGE_TIER'::text) OR (((action)::text = 'SUSPEND'::text) AND ((from_value)::text = 'ACTIVE'::text) AND ((to_value)::text = 'SUSPENDED'::text)) OR (((action)::text = 'REACTIVATE'::text) AND ((from_value)::text = 'SUSPENDED'::text) AND ((to_value)::text = 'ACTIVE'::text)) OR (((action)::text = 'CLOSE'::text) AND ((from_value)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[])) AND ((to_value)::text = 'CLOSED'::text))))
);


--
-- Name: TABLE merchant_event; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_event IS 'Platform actions on a shop (suspend, reactivate, close, change commission tier): who, when and why. Append-only.';


--
-- Name: COLUMN merchant_event.from_value; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.merchant_event.from_value IS 'Value before the action: a merchant status for SUSPEND/REACTIVATE/CLOSE, a tier code for CHANGE_TIER.';


--
-- Name: merchant_event_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.merchant_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.merchant_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: merchant_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.merchant ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.merchant_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: merchant_payout_account; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_payout_account (
    merchant_id bigint NOT NULL,
    method character varying(16) NOT NULL,
    account_cipher text NOT NULL,
    account_mask character varying(40) NOT NULL,
    bank_name character varying(80),
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_payout_account_bank CHECK ((((method)::text <> 'BANK_CARD'::text) OR ((bank_name IS NOT NULL) AND (length(btrim((bank_name)::text)) > 0)))),
    CONSTRAINT ck_merchant_payout_account_cipher CHECK ((length(account_cipher) > 0)),
    CONSTRAINT ck_merchant_payout_account_mask CHECK ((length(btrim((account_mask)::text)) > 0)),
    CONSTRAINT ck_merchant_payout_account_method CHECK (((method)::text = ANY ((ARRAY['ALIPAY'::character varying, 'BANK_CARD'::character varying])::text[])))
);


--
-- Name: TABLE merchant_payout_account; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_payout_account IS 'Where the platform pays a merchant out: one account per shop. Holder name and account number are encrypted together.';


--
-- Name: merchant_return_address; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_return_address (
    merchant_id bigint NOT NULL,
    receiver_name character varying(60) NOT NULL,
    receiver_phone character varying(30) NOT NULL,
    province character varying(40) NOT NULL,
    city character varying(40) NOT NULL,
    district character varying(40),
    detail character varying(200) NOT NULL,
    postal_code character varying(12),
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_return_address_text CHECK (((length(btrim((receiver_name)::text)) > 0) AND (length(btrim((receiver_phone)::text)) > 0) AND (length(btrim((province)::text)) > 0) AND (length(btrim((city)::text)) > 0) AND (length(btrim((detail)::text)) > 0)))
);


--
-- Name: TABLE merchant_return_address; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_return_address IS 'Where buyers send returned goods. Snapshotted into after_sale when a return is approved.';


--
-- Name: merchant_settlement; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_settlement (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    merchant_id bigint NOT NULL,
    payment_method character varying(16) NOT NULL,
    gross_amount numeric(19,2),
    shipping_amount numeric(19,2),
    commission_rate numeric(6,4),
    commission_amount numeric(19,2),
    net_amount numeric(19,2),
    points bigint,
    settled_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_merchant_settlement_method CHECK (((payment_method)::text = ANY ((ARRAY['POINTS'::character varying, 'BALANCE'::character varying, 'CASH'::character varying])::text[]))),
    CONSTRAINT ck_merchant_settlement_value CHECK (((((payment_method)::text = 'POINTS'::text) AND (points IS NOT NULL) AND (points > 0) AND (gross_amount IS NULL) AND (shipping_amount IS NULL) AND (commission_rate IS NULL) AND (commission_amount IS NULL) AND (net_amount IS NULL)) OR (((payment_method)::text = ANY ((ARRAY['BALANCE'::character varying, 'CASH'::character varying])::text[])) AND (points IS NULL) AND (gross_amount IS NOT NULL) AND (gross_amount > (0)::numeric) AND (shipping_amount IS NOT NULL) AND (shipping_amount >= (0)::numeric) AND (shipping_amount < gross_amount) AND (commission_rate IS NOT NULL) AND (commission_rate >= (0)::numeric) AND (commission_rate < (1)::numeric) AND (commission_amount IS NOT NULL) AND (commission_amount = round(((gross_amount - shipping_amount) * commission_rate), 2)) AND (net_amount IS NOT NULL) AND (net_amount = (gross_amount - commission_amount)))))
);


--
-- Name: TABLE merchant_settlement; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_settlement IS 'One row per settled order: what the merchant earned and the commission taken at settlement time. Points orders credit the shop owner in full.';


--
-- Name: merchant_settlement_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.merchant_settlement ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.merchant_settlement_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: merchant_shipping_policy; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_shipping_policy (
    merchant_id bigint NOT NULL,
    fee_amount numeric(19,2) DEFAULT 0 NOT NULL,
    fee_points bigint DEFAULT 0 NOT NULL,
    free_over_amount numeric(19,2),
    free_over_points bigint,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_shipping_policy_fee CHECK (((fee_amount >= (0)::numeric) AND (fee_amount <= 999.99) AND (fee_points >= 0) AND (fee_points <= 1000000))),
    CONSTRAINT ck_merchant_shipping_policy_free CHECK ((((free_over_amount IS NULL) OR (free_over_amount > (0)::numeric)) AND ((free_over_points IS NULL) OR (free_over_points > 0))))
);


--
-- Name: TABLE merchant_shipping_policy; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_shipping_policy IS 'Per-shop shipping fee, one charge per order: in money for orders paid in money, in points for orders paid in points.';


--
-- Name: merchant_tier; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_tier (
    code character varying(32) NOT NULL,
    display_name character varying(60) NOT NULL,
    commission_rate numeric(6,4) NOT NULL,
    description character varying(300),
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_tier_code CHECK (((code)::text ~ '^[A-Z][A-Z0-9_]*$'::text)),
    CONSTRAINT ck_merchant_tier_name CHECK ((length(btrim((display_name)::text)) > 0)),
    CONSTRAINT ck_merchant_tier_rate CHECK (((commission_rate >= (0)::numeric) AND (commission_rate < (1)::numeric)))
);


--
-- Name: TABLE merchant_tier; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_tier IS 'Admin-configured merchant tiers. Commission is a business policy, not a code constant.';


--
-- Name: COLUMN merchant_tier.commission_rate; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.merchant_tier.commission_rate IS 'Platform commission as a fraction, e.g. 0.0500 = 5%. Bounded below 1 so a tier can never consume the whole order.';


--
-- Name: merchant_withdrawal; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.merchant_withdrawal (
    id bigint NOT NULL,
    withdrawal_no character varying(40) NOT NULL,
    merchant_id bigint NOT NULL,
    amount numeric(19,2) NOT NULL,
    status character varying(16) NOT NULL,
    payout_method character varying(16) NOT NULL,
    payout_account_cipher text NOT NULL,
    payout_account_mask character varying(40) NOT NULL,
    payout_bank_name character varying(80),
    requested_by bigint NOT NULL,
    requested_at timestamp with time zone NOT NULL,
    handled_by bigint,
    processing_at timestamp with time zone,
    closed_at timestamp with time zone,
    payment_reference character varying(100),
    reject_reason character varying(300),
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_merchant_withdrawal_amount CHECK ((amount > (0)::numeric)),
    CONSTRAINT ck_merchant_withdrawal_closed CHECK ((((status)::text = ANY ((ARRAY['REQUESTED'::character varying, 'PROCESSING'::character varying])::text[])) = (closed_at IS NULL))),
    CONSTRAINT ck_merchant_withdrawal_handler CHECK ((((status)::text = ANY ((ARRAY['REQUESTED'::character varying, 'CANCELLED'::character varying])::text[])) = (handled_by IS NULL))),
    CONSTRAINT ck_merchant_withdrawal_method CHECK (((payout_method)::text = ANY ((ARRAY['ALIPAY'::character varying, 'BANK_CARD'::character varying])::text[]))),
    CONSTRAINT ck_merchant_withdrawal_processing CHECK ((((status)::text = 'REJECTED'::text) OR (((status)::text = ANY ((ARRAY['PROCESSING'::character varying, 'PAID'::character varying])::text[])) AND (processing_at IS NOT NULL)) OR (((status)::text = ANY ((ARRAY['REQUESTED'::character varying, 'CANCELLED'::character varying])::text[])) AND (processing_at IS NULL)))),
    CONSTRAINT ck_merchant_withdrawal_reference CHECK (((((status)::text = 'PAID'::text) = (payment_reference IS NOT NULL)) AND ((payment_reference IS NULL) OR (length(btrim((payment_reference)::text)) > 0)))),
    CONSTRAINT ck_merchant_withdrawal_reject_reason CHECK (((((status)::text = 'REJECTED'::text) = (reject_reason IS NOT NULL)) AND ((reject_reason IS NULL) OR (length(btrim((reject_reason)::text)) > 0)))),
    CONSTRAINT ck_merchant_withdrawal_status CHECK (((status)::text = ANY ((ARRAY['REQUESTED'::character varying, 'PROCESSING'::character varying, 'PAID'::character varying, 'REJECTED'::character varying, 'CANCELLED'::character varying])::text[])))
);


--
-- Name: TABLE merchant_withdrawal; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.merchant_withdrawal IS 'Merchant payout requests, paid out by hand by the platform. Available = settled net amount - (REQUESTED + PROCESSING + PAID withdrawals).';


--
-- Name: merchant_withdrawal_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.merchant_withdrawal ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.merchant_withdrawal_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: order_event; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.order_event (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    from_status character varying(24),
    to_status character varying(24) NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_id bigint,
    note character varying(300),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_order_event_actor CHECK (((actor_type)::text = ANY ((ARRAY['BUYER'::character varying, 'MERCHANT'::character varying, 'ADMIN'::character varying, 'SYSTEM'::character varying])::text[]))),
    CONSTRAINT ck_order_event_from CHECK (((from_status IS NULL) OR ((from_status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'PAID'::character varying, 'SHIPPED'::character varying, 'FULFILLED'::character varying, 'CANCELLED'::character varying, 'REFUNDED'::character varying])::text[])))),
    CONSTRAINT ck_order_event_to CHECK (((to_status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'PAID'::character varying, 'SHIPPED'::character varying, 'FULFILLED'::character varying, 'CANCELLED'::character varying, 'REFUNDED'::character varying])::text[])))
);


--
-- Name: TABLE order_event; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.order_event IS 'Order transition audit trail. from_status NULL marks the creation event.';


--
-- Name: order_event_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.order_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.order_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: order_line; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.order_line (
    id bigint NOT NULL,
    order_id bigint NOT NULL,
    product_id bigint,
    sku_id bigint,
    product_title character varying(120) NOT NULL,
    sku_name character varying(80) NOT NULL,
    unit_price_amount numeric(19,2),
    unit_price_points bigint,
    quantity integer NOT NULL,
    line_total_amount numeric(19,2) DEFAULT 0 NOT NULL,
    line_total_points bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    image_url character varying(500),
    CONSTRAINT ck_order_line_has_price CHECK (((unit_price_amount IS NOT NULL) OR (unit_price_points IS NOT NULL))),
    CONSTRAINT ck_order_line_image_url CHECK (((image_url IS NULL) OR (length(btrim((image_url)::text)) > 0))),
    CONSTRAINT ck_order_line_price_amount CHECK (((unit_price_amount IS NULL) OR (unit_price_amount > (0)::numeric))),
    CONSTRAINT ck_order_line_price_points CHECK (((unit_price_points IS NULL) OR (unit_price_points > 0))),
    CONSTRAINT ck_order_line_quantity CHECK (((quantity >= 1) AND (quantity <= 999))),
    CONSTRAINT ck_order_line_total_amount CHECK ((((unit_price_amount IS NULL) AND (line_total_amount = (0)::numeric)) OR (line_total_amount = (unit_price_amount * (quantity)::numeric)))),
    CONSTRAINT ck_order_line_total_points CHECK ((((unit_price_points IS NULL) AND (line_total_points = 0)) OR (line_total_points = (unit_price_points * quantity))))
);


--
-- Name: TABLE order_line; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.order_line IS 'Snapshot line: title and prices are frozen at checkout; product_id/sku_id are lineage refs only (SET NULL).';


--
-- Name: COLUMN order_line.image_url; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.order_line.image_url IS 'Checkout snapshot of the purchased SKU image or product cover image URL.';


--
-- Name: order_line_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.order_line ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.order_line_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: order_line_image_review; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.order_line_image_review (
    order_line_id bigint NOT NULL,
    previous_url character varying(500) NOT NULL,
    recorded_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_order_line_image_review_url CHECK ((length(btrim((previous_url)::text)) > 0))
);


--
-- Name: TABLE order_line_image_review; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.order_line_image_review IS 'Original images on legacy order lines without stable product identity; retained for evidence-based reconciliation.';


--
-- Name: order_shipment; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.order_shipment (
    order_id bigint NOT NULL,
    receiver_name character varying(60) NOT NULL,
    receiver_phone character varying(30) NOT NULL,
    province character varying(40) NOT NULL,
    city character varying(40) NOT NULL,
    district character varying(40),
    detail character varying(200) NOT NULL,
    postal_code character varying(12),
    carrier character varying(40),
    tracking_no character varying(60),
    shipped_at timestamp with time zone,
    merchant_note character varying(300),
    confirmed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    delivery_method character varying(16) DEFAULT 'EXPRESS'::character varying NOT NULL,
    CONSTRAINT ck_order_shipment_confirmed CHECK (((confirmed_at IS NULL) OR (shipped_at IS NOT NULL))),
    CONSTRAINT ck_order_shipment_delivery_method CHECK (((delivery_method)::text = ANY ((ARRAY['EXPRESS'::character varying, 'OFFLINE'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_order_shipment_detail CHECK ((length(btrim((detail)::text)) > 0)),
    CONSTRAINT ck_order_shipment_receiver_name CHECK ((length(btrim((receiver_name)::text)) > 0)),
    CONSTRAINT ck_order_shipment_receiver_phone CHECK ((length(btrim((receiver_phone)::text)) > 0)),
    CONSTRAINT ck_order_shipment_shipped CHECK ((((shipped_at IS NULL) AND (carrier IS NULL) AND (tracking_no IS NULL) AND (confirmed_at IS NULL)) OR ((shipped_at IS NOT NULL) AND ((((delivery_method)::text = 'EXPRESS'::text) AND (carrier IS NOT NULL) AND (tracking_no IS NOT NULL) AND (length(btrim((carrier)::text)) > 0) AND (length(btrim((tracking_no)::text)) > 0)) OR (((delivery_method)::text = 'OFFLINE'::text) AND (carrier IS NULL) AND (tracking_no IS NULL))))))
);


--
-- Name: TABLE order_shipment; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.order_shipment IS 'Delivery record of an order: receiver snapshot taken at checkout plus carrier/tracking filled at ship time. Every order has one, except orders placed before V57.';


--
-- Name: COLUMN order_shipment.delivery_method; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.order_shipment.delivery_method IS 'EXPRESS requires tracking on shipment; OFFLINE preserves confirmed handover without fabricated tracking; UNKNOWN is unshipped.';


--
-- Name: payment_attempt; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.payment_attempt (
    id bigint NOT NULL,
    pay_no character varying(40) NOT NULL,
    order_id bigint NOT NULL,
    channel character varying(16) DEFAULT 'EPAY'::character varying NOT NULL,
    amount numeric(19,2) NOT NULL,
    status character varying(16) DEFAULT 'CREATED'::character varying NOT NULL,
    channel_trade_no character varying(64),
    raw_notify jsonb,
    notify_count integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    paid_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    import_batch_id character varying(80),
    CONSTRAINT ck_payment_attempt_amount CHECK ((amount > (0)::numeric)),
    CONSTRAINT ck_payment_attempt_notify_object CHECK (((raw_notify IS NULL) OR (jsonb_typeof(raw_notify) = 'object'::text))),
    CONSTRAINT ck_payment_attempt_paid CHECK ((((status)::text = ANY ((ARRAY['PAID'::character varying, 'UNAPPLIED'::character varying, 'RETURNED'::character varying])::text[])) = (paid_at IS NOT NULL))),
    CONSTRAINT ck_payment_attempt_status CHECK (((status)::text = ANY ((ARRAY['CREATED'::character varying, 'PAID'::character varying, 'CLOSED'::character varying, 'UNAPPLIED'::character varying, 'RETURNED'::character varying])::text[]))),
    CONSTRAINT ck_payment_attempt_trade_no CHECK ((((status)::text = ANY ((ARRAY['PAID'::character varying, 'UNAPPLIED'::character varying, 'RETURNED'::character varying])::text[])) = (channel_trade_no IS NOT NULL)))
);


--
-- Name: TABLE payment_attempt; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.payment_attempt IS 'Cash payment attempt, one channel order (out_trade_no) per initiation. Per order at most one PAID attempt; UNAPPLIED keeps money that arrived after the order could no longer be paid, which must be refunded.';


--
-- Name: COLUMN payment_attempt.status; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.payment_attempt.status IS 'CREATED -> PAID (settled the order) | UNAPPLIED (money received but the order was no longer payable: refund) -> RETURNED (refunded) | CLOSED (no longer checked; a late payment still settles a pending order, otherwise it turns UNAPPLIED).';


--
-- Name: COLUMN payment_attempt.paid_at; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.payment_attempt.paid_at IS 'When the channel received the money, for both PAID and UNAPPLIED.';


--
-- Name: payment_attempt_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.payment_attempt ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.payment_attempt_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: payment_group; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.payment_group (
    id bigint NOT NULL,
    out_trade_no character varying(40) NOT NULL,
    buyer_user_id bigint NOT NULL,
    channel character varying(16) DEFAULT 'EPAY'::character varying NOT NULL,
    total_amount numeric(19,2) NOT NULL,
    status character varying(16) DEFAULT 'CREATED'::character varying NOT NULL,
    channel_trade_no character varying(64),
    raw_notify jsonb,
    notify_count integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    paid_at timestamp with time zone,
    cancelled_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_payment_group_amount CHECK ((total_amount > (0)::numeric)),
    CONSTRAINT ck_payment_group_cancelled CHECK ((((status)::text = 'CANCELLED'::text) = (cancelled_at IS NOT NULL))),
    CONSTRAINT ck_payment_group_notify_object CHECK (((raw_notify IS NULL) OR (jsonb_typeof(raw_notify) = 'object'::text))),
    CONSTRAINT ck_payment_group_paid CHECK ((((status)::text = ANY ((ARRAY['PAID'::character varying, 'UNAPPLIED'::character varying])::text[])) = (paid_at IS NOT NULL))),
    CONSTRAINT ck_payment_group_status CHECK (((status)::text = ANY ((ARRAY['CREATED'::character varying, 'PAID'::character varying, 'CANCELLED'::character varying, 'UNAPPLIED'::character varying])::text[]))),
    CONSTRAINT ck_payment_group_trade_no CHECK ((((status)::text = ANY ((ARRAY['PAID'::character varying, 'UNAPPLIED'::character varying])::text[])) = (channel_trade_no IS NOT NULL)))
);


--
-- Name: TABLE payment_group; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.payment_group IS 'Combined cash payment group linking one gateway out_trade_no to one or more PENDING_PAYMENT cash-payable Mall orders owned by the same buyer.';


--
-- Name: payment_group_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.payment_group ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.payment_group_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: payment_group_order; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.payment_group_order (
    group_id bigint NOT NULL,
    order_id bigint NOT NULL,
    share_amount numeric(19,2) NOT NULL,
    CONSTRAINT ck_payment_group_order_share CHECK ((share_amount > (0)::numeric))
);


--
-- Name: TABLE payment_group_order; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.payment_group_order IS 'Orders included in a commerce.payment_group together with each order''s cash share amount for atomic settlement and independent per-order refunds.';


--
-- Name: product; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product (
    id bigint NOT NULL,
    merchant_id bigint NOT NULL,
    category_id bigint,
    title character varying(120) NOT NULL,
    subtitle character varying(200),
    description text,
    cover_url character varying(500),
    status character varying(24) DEFAULT 'DRAFT'::character varying NOT NULL,
    reviewer_user_id bigint,
    review_note character varying(500),
    reviewed_at timestamp with time zone,
    listed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    video_url character varying(500),
    CONSTRAINT ck_product_listed_at CHECK ((((status)::text <> 'LISTED'::text) OR (listed_at IS NOT NULL))),
    CONSTRAINT ck_product_reviewed CHECK ((((status)::text <> ALL ((ARRAY['REJECTED'::character varying, 'SUSPENDED'::character varying])::text[])) OR ((reviewer_user_id IS NOT NULL) AND (reviewed_at IS NOT NULL) AND (review_note IS NOT NULL) AND (length(btrim((review_note)::text)) > 0)))),
    CONSTRAINT ck_product_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'IN_REVIEW'::character varying, 'LISTED'::character varying, 'REJECTED'::character varying, 'DELISTED'::character varying, 'SUSPENDED'::character varying])::text[]))),
    CONSTRAINT ck_product_title CHECK ((length(btrim((title)::text)) > 0)),
    CONSTRAINT ck_product_video_url CHECK (((video_url IS NULL) OR (length(btrim((video_url)::text)) > 0)))
);


--
-- Name: TABLE product; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product IS 'Merchant listing. Review is a runtime toggle (mall_policy.requireProductReview), never a DB constraint; REJECTED/SUSPENDED stay admin-only regardless.';


--
-- Name: COLUMN product.description; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product.description IS 'Canonical sanitized HTML. Importers must convert source data before writing.';


--
-- Name: COLUMN product.status; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product.status IS 'DELISTED is merchant self-unlist (reversible by the merchant); SUSPENDED is a platform takedown the merchant cannot undo.';


--
-- Name: COLUMN product.video_url; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product.video_url IS 'Optional main showcase video URL displayed on the product detail stage.';


--
-- Name: product_attribute; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_attribute (
    id bigint NOT NULL,
    product_id bigint NOT NULL,
    sort_order integer NOT NULL,
    name character varying(40) NOT NULL,
    value character varying(200) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_product_attribute_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_product_attribute_sort CHECK ((sort_order >= 0)),
    CONSTRAINT ck_product_attribute_value CHECK ((length(btrim((value)::text)) > 0))
);


--
-- Name: TABLE product_attribute; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_attribute IS '商品参数：材质 / 尺寸 / 工艺这类规格说明，按 sort_order 成表展示。';


--
-- Name: product_attribute_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product_attribute ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_attribute_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_category; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_category (
    id bigint NOT NULL,
    parent_id bigint,
    slug character varying(60) NOT NULL,
    display_name character varying(60) NOT NULL,
    description character varying(300),
    "position" integer DEFAULT 0 NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_product_category_name CHECK ((length(btrim((display_name)::text)) > 0)),
    CONSTRAINT ck_product_category_not_self_parent CHECK (((parent_id IS NULL) OR (parent_id <> id))),
    CONSTRAINT ck_product_category_slug CHECK (((slug)::text ~ '^[a-z0-9][a-z0-9-]*$'::text))
);


--
-- Name: TABLE product_category; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_category IS 'Storefront taxonomy. Separate from the content taxonomy on purpose: "what to buy" and "what to watch" evolve independently.';


--
-- Name: product_category_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product_category ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_category_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_description_image; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_description_image (
    product_id bigint NOT NULL,
    asset_id bigint NOT NULL
);


--
-- Name: TABLE product_description_image; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_description_image IS 'Validated body-image references. Product gallery and cover remain separate.';


--
-- Name: product_discount; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_discount (
    product_id bigint CONSTRAINT product_flash_sale_product_id_not_null NOT NULL,
    discount_rate numeric(3,2) CONSTRAINT product_flash_sale_discount_rate_not_null NOT NULL,
    starts_at timestamp with time zone CONSTRAINT product_flash_sale_starts_at_not_null NOT NULL,
    ends_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP CONSTRAINT product_flash_sale_updated_at_not_null NOT NULL,
    version bigint DEFAULT 0 CONSTRAINT product_flash_sale_version_not_null NOT NULL,
    name character varying(60),
    CONSTRAINT ck_product_discount_name CHECK (((name IS NULL) OR (length(btrim((name)::text)) > 0))),
    CONSTRAINT ck_product_discount_rate CHECK (((discount_rate >= 0.10) AND (discount_rate <= 0.99))),
    CONSTRAINT ck_product_discount_window CHECK (((ends_at IS NULL) OR ((ends_at > starts_at) AND (ends_at <= (starts_at + '31 days'::interval)))))
);


--
-- Name: TABLE product_discount; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_discount IS 'One discount per product. All SKU prices use discount_rate; no end time means an ongoing promotion.';


--
-- Name: COLUMN product_discount.ends_at; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_discount.ends_at IS 'Exclusive end time; NULL means no scheduled end.';


--
-- Name: COLUMN product_discount.name; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_discount.name IS 'Optional promotion name shown to customers.';


--
-- Name: product_evaluation; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_evaluation (
    id bigint NOT NULL,
    product_id bigint NOT NULL,
    order_line_id bigint,
    author_user_id bigint NOT NULL,
    score smallint NOT NULL,
    content character varying(500),
    is_anonymous boolean DEFAULT false NOT NULL,
    reply_content character varying(500),
    replied_at timestamp with time zone,
    hidden_by bigint,
    hidden_reason character varying(200),
    hidden_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    is_system_default boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_product_evaluation_content CHECK (((content IS NULL) OR (length(btrim((content)::text)) > 0))),
    CONSTRAINT ck_product_evaluation_hidden CHECK ((((hidden_at IS NULL) = (hidden_reason IS NULL)) AND ((hidden_reason IS NULL) OR (length(btrim((hidden_reason)::text)) > 0)) AND ((hidden_by IS NULL) OR (hidden_at IS NOT NULL)))),
    CONSTRAINT ck_product_evaluation_reply CHECK ((((reply_content IS NULL) = (replied_at IS NULL)) AND ((reply_content IS NULL) OR (length(btrim((reply_content)::text)) > 0)))),
    CONSTRAINT ck_product_evaluation_score CHECK (((score >= 1) AND (score <= 5))),
    CONSTRAINT ck_product_evaluation_system_default CHECK (((NOT is_system_default) OR ((content IS NULL) AND (score = 5) AND (NOT is_anonymous))))
);


--
-- Name: TABLE product_evaluation; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_evaluation IS 'Buyer evaluation of one purchase (one order line). order_line_id IS NULL only for evaluations imported from the legacy site.';


--
-- Name: COLUMN product_evaluation.hidden_at; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_evaluation.hidden_at IS 'Platform takedown. Hidden evaluations are excluded from storefront lists and summaries; merchants cannot hide.';


--
-- Name: COLUMN product_evaluation.is_system_default; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_evaluation.is_system_default IS 'Recorded by the system when the buyer did not evaluate in time: no text, always 5 stars, author never shown publicly, not repliable.';


--
-- Name: product_evaluation_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product_evaluation ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_evaluation_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_evaluation_image; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_evaluation_image (
    id bigint NOT NULL,
    evaluation_id bigint NOT NULL,
    sort_order integer NOT NULL,
    image_url character varying(500) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_product_evaluation_image_sort CHECK ((sort_order >= 0)),
    CONSTRAINT ck_product_evaluation_image_url CHECK ((((image_url)::text ~ '^https://[^[:space:]/@]+/'::text) OR ((image_url)::text ~ '^/api/v1/media/[1-9][0-9]{0,17}/content$'::text)))
);


--
-- Name: TABLE product_evaluation_image; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_evaluation_image IS 'Buyer photos attached to an evaluation, in upload order. Insert-only: evaluations are immutable once submitted.';


--
-- Name: product_evaluation_image_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product_evaluation_image ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_evaluation_image_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_favorite; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_favorite (
    user_id bigint NOT NULL,
    product_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE product_favorite; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_favorite IS 'Buyer wishlist. One row per (user, product); deleting either side removes it.';


--
-- Name: product_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_image; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_image (
    id bigint NOT NULL,
    product_id bigint NOT NULL,
    sort_order integer NOT NULL,
    image_url character varying(500) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_product_image_sort CHECK ((sort_order >= 0)),
    CONSTRAINT ck_product_image_url CHECK ((length(btrim((image_url)::text)) > 0))
);


--
-- Name: TABLE product_image; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_image IS '商品图册：详情页的浏览序列。列表页缩略图走 product.cover_url，不查这张表。';


--
-- Name: COLUMN product_image.sort_order; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_image.sort_order IS '展示序号，0 起，同商品内唯一。第 0 张即详情页默认主图。';


--
-- Name: product_image_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product_image ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_image_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_media_asset; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_media_asset (
    product_id bigint NOT NULL,
    asset_id bigint NOT NULL
);


--
-- Name: TABLE product_media_asset; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_media_asset IS 'Validated media-asset references used by product cover, showcase video, gallery, and SKU images.';


--
-- Name: product_sku; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_sku (
    id bigint NOT NULL,
    product_id bigint NOT NULL,
    sku_code character varying(64),
    display_name character varying(80) NOT NULL,
    price_amount numeric(19,2),
    price_points bigint,
    original_amount numeric(19,2),
    stock_quantity integer,
    "position" integer DEFAULT 0 NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    image_url character varying(500),
    CONSTRAINT ck_product_sku_amount CHECK (((price_amount IS NULL) OR (price_amount > (0)::numeric))),
    CONSTRAINT ck_product_sku_has_price CHECK (((price_amount IS NOT NULL) OR (price_points IS NOT NULL))),
    CONSTRAINT ck_product_sku_name CHECK ((length(btrim((display_name)::text)) > 0)),
    CONSTRAINT ck_product_sku_original CHECK (((original_amount IS NULL) OR ((price_amount IS NOT NULL) AND (original_amount >= price_amount)))),
    CONSTRAINT ck_product_sku_points CHECK (((price_points IS NULL) OR (price_points > 0))),
    CONSTRAINT ck_product_sku_stock CHECK (((stock_quantity IS NULL) OR (stock_quantity >= 0)))
);


--
-- Name: TABLE product_sku; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_sku IS 'Sellable unit. Single-variant products still get exactly one row so order lines always point at a SKU and price/stock have one home.';


--
-- Name: COLUMN product_sku.price_amount; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_sku.price_amount IS 'numeric(19,2) to match ledger.user_wallet.balance. The legacy WordPress shop used double(10,2); floating point money is not carried over.';


--
-- Name: COLUMN product_sku.stock_quantity; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_sku.stock_quantity IS 'NULL means unlimited. Only SKUs created before V84 can be NULL: merchants sell physical goods, so new and restocked SKUs carry a quantity.';


--
-- Name: COLUMN product_sku.image_url; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_sku.image_url IS '规格图：买家选规格时展示的图。可空——单规格或纯文字规格不该被迫传图。';


--
-- Name: product_sku_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.product_sku ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.product_sku_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: product_storefront_metrics; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.product_storefront_metrics (
    product_id bigint NOT NULL,
    sold_qty bigint DEFAULT 0 NOT NULL,
    favorite_count bigint DEFAULT 0 NOT NULL,
    visible_review_count bigint DEFAULT 0 NOT NULL,
    visible_score_sum bigint DEFAULT 0 NOT NULL,
    avg_score numeric,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    min_cash_price numeric(19,2),
    min_points_price bigint,
    CONSTRAINT ck_product_storefront_metrics_avg_score CHECK ((((visible_review_count = 0) AND (visible_score_sum = 0) AND (avg_score IS NULL)) OR ((visible_review_count > 0) AND (avg_score IS NOT NULL)))),
    CONSTRAINT ck_product_storefront_metrics_favorite_count CHECK ((favorite_count >= 0)),
    CONSTRAINT ck_product_storefront_metrics_min_cash_price CHECK (((min_cash_price IS NULL) OR (min_cash_price > (0)::numeric))),
    CONSTRAINT ck_product_storefront_metrics_min_points_price CHECK (((min_points_price IS NULL) OR (min_points_price > 0))),
    CONSTRAINT ck_product_storefront_metrics_sold_qty CHECK ((sold_qty >= 0)),
    CONSTRAINT ck_product_storefront_metrics_visible_review_count CHECK ((visible_review_count >= 0)),
    CONSTRAINT ck_product_storefront_metrics_visible_score_sum CHECK ((visible_score_sum >= 0))
);


--
-- Name: TABLE product_storefront_metrics; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.product_storefront_metrics IS '商品货架排序指标投影表：同步维护成交销量、收藏数与公开评价统计，避免列表分页扫描全量历史交易与评价表。';


--
-- Name: COLUMN product_storefront_metrics.min_cash_price; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_storefront_metrics.min_cash_price IS '在售规格（is_active = true）的最低现金价；无在售现金规格时为 NULL。';


--
-- Name: COLUMN product_storefront_metrics.min_points_price; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.product_storefront_metrics.min_points_price IS '在售规格（is_active = true）的最低积分价；无在售积分规格时为 NULL。';


--
-- Name: refund; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.refund (
    id bigint NOT NULL,
    refund_no character varying(40) NOT NULL,
    order_id bigint NOT NULL,
    after_sale_id bigint,
    payment_attempt_id bigint,
    method character varying(16) NOT NULL,
    amount numeric(19,2),
    points bigint,
    status character varying(16) NOT NULL,
    channel_response jsonb,
    failure_reason character varying(300),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    finished_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_refund_cash_attempt CHECK ((((method)::text = 'CASH'::text) = (payment_attempt_id IS NOT NULL))),
    CONSTRAINT ck_refund_failure CHECK ((((status)::text <> 'FAILED'::text) OR ((failure_reason IS NOT NULL) AND (length(btrim((failure_reason)::text)) > 0)))),
    CONSTRAINT ck_refund_finished CHECK ((((status)::text = ANY ((ARRAY['SUCCEEDED'::character varying, 'FAILED'::character varying])::text[])) = (finished_at IS NOT NULL))),
    CONSTRAINT ck_refund_method CHECK (((method)::text = ANY ((ARRAY['POINTS'::character varying, 'BALANCE'::character varying, 'CASH'::character varying])::text[]))),
    CONSTRAINT ck_refund_response_object CHECK (((channel_response IS NULL) OR (jsonb_typeof(channel_response) = 'object'::text))),
    CONSTRAINT ck_refund_source CHECK (((after_sale_id IS NOT NULL) OR ((method)::text = 'CASH'::text))),
    CONSTRAINT ck_refund_status CHECK (((status)::text = ANY ((ARRAY['PROCESSING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_refund_value CHECK (((((method)::text = 'POINTS'::text) AND (points IS NOT NULL) AND (points > 0) AND (amount IS NULL)) OR (((method)::text = ANY ((ARRAY['BALANCE'::character varying, 'CASH'::character varying])::text[])) AND (amount IS NOT NULL) AND (amount > (0)::numeric) AND (points IS NULL))))
);


--
-- Name: TABLE refund; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.refund IS 'Refund executions. Written as PROCESSING before the channel is called; UNKNOWN means the channel outcome is unclear and must be reconciled by hand, never retried automatically.';


--
-- Name: COLUMN refund.refund_no; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.refund.refund_no IS 'Refund number; also the wallet idempotency key for POINTS/BALANCE refunds.';


--
-- Name: refund_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.refund ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.refund_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: shipping_address; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.shipping_address (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    receiver_name character varying(60) NOT NULL,
    receiver_phone character varying(30) NOT NULL,
    province character varying(40) NOT NULL,
    city character varying(40) NOT NULL,
    district character varying(40),
    detail character varying(200) NOT NULL,
    postal_code character varying(12),
    is_default boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_shipping_address_city CHECK ((length(btrim((city)::text)) > 0)),
    CONSTRAINT ck_shipping_address_detail CHECK ((length(btrim((detail)::text)) > 0)),
    CONSTRAINT ck_shipping_address_province CHECK ((length(btrim((province)::text)) > 0)),
    CONSTRAINT ck_shipping_address_receiver_name CHECK ((length(btrim((receiver_name)::text)) > 0)),
    CONSTRAINT ck_shipping_address_receiver_phone CHECK ((length(btrim((receiver_phone)::text)) > 0))
);


--
-- Name: TABLE shipping_address; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.shipping_address IS 'Buyer address book. Orders snapshot it into order_shipment; editing an address never rewrites a placed order.';


--
-- Name: shipping_address_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.shipping_address ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.shipping_address_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: shop_order; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.shop_order (
    id bigint NOT NULL,
    order_no character varying(32) NOT NULL,
    buyer_user_id bigint NOT NULL,
    merchant_id bigint NOT NULL,
    status character varying(24) DEFAULT 'PENDING_PAYMENT'::character varying NOT NULL,
    total_amount numeric(19,2) DEFAULT 0 NOT NULL,
    total_points bigint DEFAULT 0 NOT NULL,
    idempotency_key character varying(80),
    paid_at timestamp with time zone,
    cancelled_at timestamp with time zone,
    cancel_reason character varying(300),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    payment_method character varying(16),
    settled_at timestamp with time zone,
    shipping_amount numeric(19,2) DEFAULT 0 NOT NULL,
    shipping_points bigint DEFAULT 0 NOT NULL,
    discount_amount numeric(19,2) DEFAULT 0 NOT NULL,
    import_batch_id character varying(80),
    settlement_mode character varying(16) DEFAULT 'AUTOMATIC'::character varying NOT NULL,
    buyer_note character varying(300),
    CONSTRAINT ck_shop_order_cancelled CHECK ((((status)::text <> 'CANCELLED'::text) OR ((cancelled_at IS NOT NULL) AND (cancel_reason IS NOT NULL) AND (length(btrim((cancel_reason)::text)) > 0)))),
    CONSTRAINT ck_shop_order_discount CHECK ((discount_amount >= (0)::numeric)),
    CONSTRAINT ck_shop_order_external_settlement CHECK ((((settlement_mode)::text <> 'EXTERNAL'::text) OR (settled_at IS NULL))),
    CONSTRAINT ck_shop_order_paid CHECK ((((status)::text = ANY ((ARRAY['PAID'::character varying, 'SHIPPED'::character varying, 'FULFILLED'::character varying, 'REFUNDED'::character varying])::text[])) = (paid_at IS NOT NULL))),
    CONSTRAINT ck_shop_order_paid_method CHECK (((paid_at IS NOT NULL) = (payment_method IS NOT NULL))),
    CONSTRAINT ck_shop_order_payment_method CHECK (((payment_method IS NULL) OR ((payment_method)::text = ANY ((ARRAY['POINTS'::character varying, 'BALANCE'::character varying, 'CASH'::character varying])::text[])))),
    CONSTRAINT ck_shop_order_settled CHECK (((settled_at IS NULL) OR ((status)::text = 'FULFILLED'::text))),
    CONSTRAINT ck_shop_order_settlement_mode CHECK (((settlement_mode)::text = ANY ((ARRAY['AUTOMATIC'::character varying, 'EXTERNAL'::character varying])::text[]))),
    CONSTRAINT ck_shop_order_shipping CHECK (((shipping_amount >= (0)::numeric) AND (shipping_points >= 0) AND (shipping_amount <= total_amount) AND (shipping_points <= total_points))),
    CONSTRAINT ck_shop_order_status CHECK (((status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'PAID'::character varying, 'SHIPPED'::character varying, 'FULFILLED'::character varying, 'CANCELLED'::character varying, 'REFUNDED'::character varying])::text[]))),
    CONSTRAINT ck_shop_order_total_amount CHECK ((total_amount >= (0)::numeric)),
    CONSTRAINT ck_shop_order_total_points CHECK ((total_points >= 0))
);


--
-- Name: TABLE shop_order; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.shop_order IS 'One order per merchant per checkout. Points payment settles in-transaction; cash stays PENDING_PAYMENT until a callback exists.';


--
-- Name: COLUMN shop_order.status; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.shop_order.status IS 'PENDING_PAYMENT -> PAID -> SHIPPED -> FULFILLED; PENDING_PAYMENT -> CANCELLED.';


--
-- Name: COLUMN shop_order.idempotency_key; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.shop_order.idempotency_key IS 'Identifies one checkout. A multi-merchant checkout shares the key across its orders; unique per (buyer, key, merchant).';


--
-- Name: COLUMN shop_order.payment_method; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.shop_order.payment_method IS 'How the order was paid: POINTS, BALANCE or CASH (payment channel). Set together with paid_at; refunds go back the same way.';


--
-- Name: COLUMN shop_order.settled_at; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.shop_order.settled_at IS 'When the order was settled to the merchant (after the after-sales window, with no open after-sale). Settled orders can no longer be refunded.';


--
-- Name: COLUMN shop_order.settlement_mode; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON COLUMN commerce.shop_order.settlement_mode IS 'AUTOMATIC: settle in this platform; EXTERNAL: settlement is managed outside this platform, never credit twice.';


--
-- Name: shop_order_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.shop_order ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.shop_order_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: spend_discount; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.spend_discount (
    merchant_id bigint NOT NULL,
    starts_at timestamp with time zone,
    ends_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_spend_discount_window CHECK (((starts_at IS NULL) OR (ends_at IS NULL) OR (ends_at > starts_at)))
);


--
-- Name: spend_discount_tier; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.spend_discount_tier (
    merchant_id bigint NOT NULL,
    threshold_amount numeric(19,2) NOT NULL,
    discount_amount numeric(19,2) NOT NULL,
    CONSTRAINT ck_spend_discount_tier_amount CHECK (((threshold_amount > (0)::numeric) AND (discount_amount > (0)::numeric) AND (discount_amount < threshold_amount)))
);


--
-- Name: TABLE spend_discount_tier; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.spend_discount_tier IS 'Spend-and-save tiers of a shop: an order whose goods reach threshold_amount gets discount_amount off (money only).';


--
-- Name: wallet_recharge; Type: TABLE; Schema: commerce; Owner: -
--

CREATE TABLE commerce.wallet_recharge (
    id bigint NOT NULL,
    pay_no character varying(40) NOT NULL,
    user_id bigint NOT NULL,
    amount numeric(19,2) NOT NULL,
    status character varying(16) DEFAULT 'CREATED'::character varying NOT NULL,
    channel_trade_no character varying(64),
    raw_notify jsonb,
    notify_count integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    paid_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    channel character varying(32) DEFAULT 'EPAY'::character varying NOT NULL,
    import_batch_id character varying(80),
    CONSTRAINT ck_wallet_recharge_amount CHECK ((amount > (0)::numeric)),
    CONSTRAINT ck_wallet_recharge_channel CHECK ((length(btrim((channel)::text)) > 0)),
    CONSTRAINT ck_wallet_recharge_notify_object CHECK (((raw_notify IS NULL) OR (jsonb_typeof(raw_notify) = 'object'::text))),
    CONSTRAINT ck_wallet_recharge_paid CHECK ((((status)::text = ANY ((ARRAY['PAID'::character varying, 'REFUNDED'::character varying])::text[])) = (paid_at IS NOT NULL))),
    CONSTRAINT ck_wallet_recharge_status CHECK (((status)::text = ANY ((ARRAY['CREATED'::character varying, 'PAID'::character varying, 'REFUNDED'::character varying, 'CLOSED'::character varying])::text[])))
);


--
-- Name: TABLE wallet_recharge; Type: COMMENT; Schema: commerce; Owner: -
--

COMMENT ON TABLE commerce.wallet_recharge IS 'Wallet top-up via the cash channel. Settlement credits the wallet through the user-contract (idempotency key = pay_no); raw_notify keeps the channel payload for reconciliation.';


--
-- Name: wallet_recharge_id_seq; Type: SEQUENCE; Schema: commerce; Owner: -
--

ALTER TABLE commerce.wallet_recharge ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME commerce.wallet_recharge_id_seq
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
    search_text text DEFAULT ''::text NOT NULL,
    search_vector tsvector GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, search_text)) STORED,
    editor_recommendation character varying(300),
    CONSTRAINT ck_article_publish_time CHECK ((((status)::text <> 'PUBLISHED'::text) OR (published_at IS NOT NULL))),
    CONSTRAINT ck_article_rating CHECK (((content_rating)::text = ANY ((ARRAY['GENERAL'::character varying, 'TEEN'::character varying, 'ADULT'::character varying])::text[]))),
    CONSTRAINT ck_article_status CHECK (((status)::text = ANY (ARRAY[('DRAFT'::character varying)::text, ('IN_REVIEW'::character varying)::text, ('PUBLISHED'::character varying)::text, ('REJECTED'::character varying)::text, ('ARCHIVED'::character varying)::text]))),
    CONSTRAINT ck_article_title CHECK ((length(btrim((title)::text)) > 0)),
    CONSTRAINT ck_article_type CHECK (((article_type)::text = ANY (ARRAY[('VIDEO'::character varying)::text, ('MUSIC'::character varying)::text, ('LITERATURE'::character varying)::text, ('GALLERY'::character varying)::text, ('GAME'::character varying)::text]))),
    CONSTRAINT ck_article_visibility CHECK (((visibility)::text = ANY (ARRAY[('PUBLIC'::character varying)::text, ('MEMBERS_ONLY'::character varying)::text, ('PRIVATE'::character varying)::text, ('UNLISTED'::character varying)::text])))
);


--
-- Name: COLUMN article.search_text; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.article.search_text IS 'Rebuildable title/summary/plain HTML text projection; updated atomically by article writers.';


--
-- Name: COLUMN article.editor_recommendation; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.article.editor_recommendation IS 'Editor-authored section Hero recommendation; independent of the author summary.';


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
    CONSTRAINT ck_article_asset_role CHECK (((asset_role)::text = ANY ((ARRAY['ATTACHMENT'::character varying, 'PROMOTION'::character varying, 'SOURCE'::character varying, 'DOWNLOAD'::character varying, 'BODY_IMAGE'::character varying])::text[])))
);


--
-- Name: TABLE article_asset; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_asset IS '文章的附加文件（额外下载、源文件、宣传图）。封面不在这里——那是 article.cover_asset_id。注意：其中约 726 行 ATTACHMENT 与 845 行 SOURCE 的 (article_id, asset_id) 同时出现在类型化子表里（迁移时双写所致）。是否去重需要业务判断，V34 没有动它们，因为「同一文件既是分集视频又作为附件提供下载」也可能是有意的。';


--
-- Name: COLUMN article_asset.asset_role; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.article_asset.asset_role IS 'ATTACHMENT/PROMOTION/SOURCE/DOWNLOAD：审核附件，可由审核员增删；BODY_IMAGE：正文里的本站插图，按正文自动重建。';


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
-- Name: article_credit; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_credit (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    contributor_id bigint,
    credited_name character varying(200) NOT NULL,
    role character varying(24) NOT NULL,
    note character varying(200),
    source_field character varying(24) DEFAULT 'MANUAL'::character varying NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT article_credit_position_check CHECK (("position" >= 0)),
    CONSTRAINT ck_article_credit_name CHECK ((length(btrim(regexp_replace((credited_name)::text, '\s+'::text, ' '::text, 'g'::text))) > 0)),
    CONSTRAINT ck_article_credit_role CHECK (((role)::text = ANY ((ARRAY['AUTHOR'::character varying, 'ILLUSTRATOR'::character varying, 'COMPOSER'::character varying, 'ARRANGER'::character varying, 'PERFORMER'::character varying, 'LYRICIST'::character varying, 'TRANSLATOR'::character varying, 'VOICE_ACTOR'::character varying, 'DEVELOPER'::character varying, 'PUBLISHER'::character varying, 'SUBTITLER'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_article_credit_source CHECK ((((source_field)::text = 'MANUAL'::text) OR (((source_field)::text = 'ALBUM_ARTIST'::text) AND (contributor_id IS NULL) AND ((role)::text = 'OTHER'::text)) OR (((source_field)::text = 'GAME_DEVELOPER'::text) AND (contributor_id IS NULL) AND ((role)::text = 'DEVELOPER'::text))))
);


--
-- Name: TABLE article_credit; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_credit IS 'A credited-name occurrence on a work. Unverified raw names may refer to several people; preserve the text and provenance.';


--
-- Name: article_credit_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.article_credit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.article_credit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: article_download; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_download (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    policy character varying(16) DEFAULT 'ALLOW'::character varying NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_article_download_policy CHECK (((policy)::text = ANY ((ARRAY['ALLOW'::character varying, 'DISABLED'::character varying, 'SIGNIN'::character varying, 'REPLY'::character varying, 'PASS'::character varying])::text[]))),
    CONSTRAINT ck_article_download_position CHECK (("position" >= 0))
);


--
-- Name: TABLE article_download; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_download IS 'Per-work file downloads and their permissions. Stores references only; playback is independent.';


--
-- Name: article_download_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.article_download ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.article_download_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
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
    CONSTRAINT ck_article_media_role CHECK (((role)::text = ANY ((ARRAY['COVER'::character varying, 'ATTACHMENT'::character varying, 'SOURCE'::character varying, 'DOWNLOAD'::character varying, 'PROMOTION'::character varying, 'BODY_IMAGE'::character varying, 'VIDEO'::character varying, 'POSTER'::character varying, 'SUBTITLE'::character varying, 'AUDIO'::character varying, 'TRACK_COVER'::character varying, 'LYRICS'::character varying, 'GALLERY_IMAGE'::character varying, 'GALLERY_THUMBNAIL'::character varying, 'GAME_PACKAGE'::character varying])::text[]))),
    CONSTRAINT ck_article_media_source_id CHECK ((source_id >= 0)),
    CONSTRAINT ck_article_media_source_kind CHECK (((source_kind)::text = ANY ((ARRAY['ARTICLE_COVER'::character varying, 'ARTICLE_ASSET'::character varying, 'VIDEO_EPISODE'::character varying, 'VIDEO_SUBTITLE'::character varying, 'MUSIC_TRACK'::character varying, 'MUSIC_LYRICS'::character varying, 'GALLERY_IMAGE'::character varying, 'GAME_PACKAGE'::character varying, 'LITERATURE_CHAPTER_IMAGE'::character varying, 'ARTICLE_DOWNLOAD'::character varying])::text[])))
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
    target character varying(16) DEFAULT 'ARTICLE'::character varying NOT NULL,
    CONSTRAINT ck_article_review_event_action CHECK (((action)::text = ANY ((ARRAY['APPROVE'::character varying, 'REJECT'::character varying, 'REVISE'::character varying, 'TAKE_DOWN'::character varying, 'DELETE'::character varying])::text[]))),
    CONSTRAINT ck_article_review_event_target CHECK (((target)::text = ANY ((ARRAY['ARTICLE'::character varying, 'REVISION'::character varying])::text[])))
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
-- Name: article_revision; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_revision (
    article_id bigint NOT NULL,
    status character varying(24) NOT NULL,
    content jsonb NOT NULL,
    rejection_reason character varying(500),
    submitted_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_revision_content CHECK ((jsonb_typeof(content) = 'object'::text)),
    CONSTRAINT ck_article_revision_rejection CHECK ((((status)::text = 'REJECTED'::text) = (rejection_reason IS NOT NULL))),
    CONSTRAINT ck_article_revision_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'IN_REVIEW'::character varying, 'REJECTED'::character varying])::text[]))),
    CONSTRAINT ck_article_revision_submitted CHECK ((((status)::text <> 'IN_REVIEW'::text) OR (submitted_at IS NOT NULL)))
);


--
-- Name: article_revision_media; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_revision_media (
    article_id bigint NOT NULL,
    asset_id bigint NOT NULL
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
    term_id bigint NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_article_taxonomy_position CHECK (("position" >= 0)),
    CONSTRAINT ck_article_taxonomy_type CHECK (((article_type)::text = ANY ((ARRAY['VIDEO'::character varying, 'MUSIC'::character varying, 'LITERATURE'::character varying, 'GAME'::character varying, 'GALLERY'::character varying])::text[])))
);


--
-- Name: TABLE article_taxonomy; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_taxonomy IS 'Article-to-category assignments. Composite foreign keys enforce that every assigned category belongs to the same article_type.';


--
-- Name: article_trending_score; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_trending_score (
    article_id bigint NOT NULL,
    recent_trending_score double precision DEFAULT 0 NOT NULL,
    historical_trending_score double precision DEFAULT 0 NOT NULL,
    has_recent_views boolean DEFAULT false NOT NULL,
    ranking_day date NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE article_trending_score; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_trending_score IS '物化的作品热度投影表：由定时任务批量刷新，供热度排序、精选补齐与推荐召回走索引 top-N 扫描。';


--
-- Name: article_view_daily; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.article_view_daily (
    article_id bigint NOT NULL,
    viewed_on date NOT NULL,
    view_count bigint NOT NULL,
    CONSTRAINT article_view_daily_view_count_check CHECK ((view_count >= 0))
);


--
-- Name: TABLE article_view_daily; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.article_view_daily IS '每日有效浏览聚合，沿用作品、查看者、业务日期去重，不回填历史累计浏览。';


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
-- Name: contributor; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.contributor (
    id bigint NOT NULL,
    display_name character varying(200) NOT NULL,
    normalized_name character varying(200) GENERATED ALWAYS AS (btrim(regexp_replace(lower((display_name)::text), '\s+'::text, ' '::text, 'g'::text))) STORED,
    kind character varying(16) DEFAULT 'UNKNOWN'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_contributor_kind CHECK (((kind)::text = ANY ((ARRAY['PERSON'::character varying, 'GROUP'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_contributor_name CHECK ((length((normalized_name)::text) > 0))
);


--
-- Name: TABLE contributor; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.contributor IS 'Optional credited person/team directory; not a login or permission subject. No automatic account claim or name-based identity resolution.';


--
-- Name: COLUMN contributor.normalized_name; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.contributor.normalized_name IS 'Nonunique search key derived from the display name. Equal names do not prove equal identities.';


--
-- Name: contributor_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.contributor ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.contributor_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: document; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.document (
    id bigint NOT NULL,
    category_id bigint CONSTRAINT document_category_id_not_null1 NOT NULL,
    slug character varying(120) NOT NULL,
    title character varying(200) NOT NULL,
    summary character varying(500) DEFAULT ''::character varying NOT NULL,
    body_html text DEFAULT ''::text NOT NULL,
    search_text text DEFAULT ''::text NOT NULL,
    status character varying(16) DEFAULT 'DRAFT'::character varying NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_by bigint NOT NULL,
    updated_by bigint NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    published_at timestamp with time zone,
    CONSTRAINT ck_document_publication CHECK ((((status)::text <> 'PUBLISHED'::text) OR (published_at IS NOT NULL))),
    CONSTRAINT document_position_check CHECK (("position" >= 0)),
    CONSTRAINT document_slug_check CHECK (((slug)::text ~ '^[a-z0-9]+(-[a-z0-9]+)*$'::text)),
    CONSTRAINT document_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'ARCHIVED'::character varying])::text[]))),
    CONSTRAINT document_title_check CHECK ((length(TRIM(BOTH FROM title)) > 0)),
    CONSTRAINT document_version_check CHECK ((version >= 0))
);


--
-- Name: document_category; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.document_category (
    id bigint NOT NULL,
    slug character varying(80) NOT NULL,
    title character varying(100) NOT NULL,
    description character varying(300) DEFAULT ''::character varying NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT document_category_position_check CHECK (("position" >= 0)),
    CONSTRAINT document_category_slug_check CHECK (((slug)::text ~ '^[a-z0-9]+(-[a-z0-9]+)*$'::text)),
    CONSTRAINT document_category_title_check CHECK ((length(TRIM(BOTH FROM title)) > 0)),
    CONSTRAINT document_category_version_check CHECK ((version >= 0))
);


--
-- Name: document_category_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.document_category ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.document_category_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: document_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.document ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.document_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: document_image; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.document_image (
    document_id bigint NOT NULL,
    asset_id bigint NOT NULL
);


--
-- Name: document_route; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.document_route (
    path character varying(512) NOT NULL,
    document_id bigint NOT NULL,
    CONSTRAINT document_route_path_check CHECK ((((path)::text ~ '^/[^?#]*$'::text) AND ((path)::text !~~ '//%'::text)))
);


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
-- Name: COLUMN game_article.developer; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.game_article.developer IS 'Authoritative developer text during transition; projected to article_credit source GAME_DEVELOPER.';


--
-- Name: game_download_link; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.game_download_link (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    release_id bigint NOT NULL,
    label character varying(100) NOT NULL,
    url character varying(2048) NOT NULL,
    extraction_code character varying(32),
    platform character varying(32) DEFAULT 'OTHER'::character varying NOT NULL,
    "position" integer NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    download_policy character varying(16) DEFAULT 'ALLOW'::character varying NOT NULL,
    CONSTRAINT ck_game_download_link_code CHECK (((extraction_code IS NULL) OR (btrim((extraction_code)::text) <> ''::text))),
    CONSTRAINT ck_game_download_link_label CHECK ((btrim((label)::text) <> ''::text)),
    CONSTRAINT ck_game_download_link_platform CHECK (((platform)::text = ANY ((ARRAY['WINDOWS'::character varying, 'MACOS'::character varying, 'LINUX'::character varying, 'ANDROID'::character varying, 'IOS'::character varying, 'WEB'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_game_download_link_position CHECK (("position" >= 0)),
    CONSTRAINT ck_game_download_link_url CHECK (((url)::text ~ '^https://[^/?#@[:space:]]+'::text)),
    CONSTRAINT ck_game_link_download_policy CHECK (((download_policy)::text = ANY ((ARRAY['ALLOW'::character varying, 'DISABLED'::character varying, 'SIGNIN'::character varying, 'REPLY'::character varying, 'PASS'::character varying])::text[])))
);


--
-- Name: game_download_link_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.game_download_link ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.game_download_link_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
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
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    release_id bigint NOT NULL,
    label character varying(100),
    CONSTRAINT ck_game_package_architecture CHECK (((architecture)::text = ANY ((ARRAY['ANY'::character varying, 'X86'::character varying, 'X64'::character varying, 'ARM'::character varying, 'ARM64'::character varying])::text[]))),
    CONSTRAINT ck_game_package_label CHECK (((label IS NULL) OR (btrim((label)::text) <> ''::text))),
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
-- Name: game_release; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.game_release (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    version_name character varying(64),
    release_date date,
    notes character varying(2000),
    "position" integer NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_game_release_position CHECK (("position" >= 0)),
    CONSTRAINT ck_game_release_version CHECK (((version_name IS NULL) OR (btrim((version_name)::text) <> ''::text)))
);


--
-- Name: game_release_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.game_release ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.game_release_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: hero_pick; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.hero_pick (
    article_type character varying(24) NOT NULL,
    "position" smallint NOT NULL,
    article_id bigint NOT NULL,
    updated_by bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_hero_pick_position CHECK ((("position" >= 1) AND ("position" <= 12)))
);


--
-- Name: TABLE hero_pick; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.hero_pick IS 'Editor-curated Hero works ordered per content channel; composite FK guarantees channel consistency.';


--
-- Name: hero_pick_channel; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.hero_pick_channel (
    article_type character varying(24) NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_by bigint,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_hero_pick_channel_type CHECK (((article_type)::text = ANY ((ARRAY['VIDEO'::character varying, 'MUSIC'::character varying, 'LITERATURE'::character varying, 'GALLERY'::character varying, 'GAME'::character varying])::text[]))),
    CONSTRAINT ck_hero_pick_channel_version CHECK ((version >= 0))
);


--
-- Name: TABLE hero_pick_channel; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.hero_pick_channel IS 'Per-channel optimistic lock and audit metadata for content Hero curation.';


--
-- Name: literature_article; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.literature_article (
    article_id bigint NOT NULL,
    word_count integer DEFAULT 0 NOT NULL,
    reading_minutes integer DEFAULT 0 NOT NULL,
    download_policy character varying(16) DEFAULT 'ALLOW'::character varying NOT NULL,
    CONSTRAINT ck_literature_counts CHECK (((word_count >= 0) AND (reading_minutes >= 0))),
    CONSTRAINT ck_literature_download_policy CHECK (((download_policy)::text = ANY ((ARRAY['ALLOW'::character varying, 'DISABLED'::character varying, 'SIGNIN'::character varying, 'REPLY'::character varying, 'PASS'::character varying])::text[])))
);


--
-- Name: literature_chapter; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.literature_chapter (
    id bigint NOT NULL,
    article_id bigint NOT NULL,
    "position" integer NOT NULL,
    title character varying(200) NOT NULL,
    body_html text NOT NULL,
    search_text text DEFAULT ''::text NOT NULL,
    word_count integer DEFAULT 0 NOT NULL,
    published_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_literature_chapter_position CHECK (("position" >= 0)),
    CONSTRAINT ck_literature_chapter_title CHECK ((btrim((title)::text) <> ''::text)),
    CONSTRAINT ck_literature_chapter_word_count CHECK ((word_count >= 0))
);


--
-- Name: COLUMN literature_chapter.search_text; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.literature_chapter.search_text IS '可重建的检索投影：章节标题 + 换行 + 正文纯文本，随标题、正文在同一条写入里重算';


--
-- Name: COLUMN literature_chapter.published_at; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.literature_chapter.published_at IS '这一章首次对读者可见的时间：作品发布时已有的章节取发布时间，之后加进来的章节取所在修订稿生效的时间';


--
-- Name: literature_chapter_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.literature_chapter ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.literature_chapter_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: literature_chapter_image; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.literature_chapter_image (
    chapter_id bigint NOT NULL,
    asset_id bigint NOT NULL,
    "position" integer NOT NULL,
    CONSTRAINT ck_literature_chapter_image_position CHECK (("position" >= 0))
);


--
-- Name: literature_reading_progress; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.literature_reading_progress (
    user_id bigint NOT NULL,
    article_id bigint NOT NULL,
    chapter_id bigint NOT NULL,
    scroll_ratio double precision DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_literature_reading_progress_scroll_ratio CHECK (((scroll_ratio >= (0)::double precision) AND (scroll_ratio <= (1)::double precision)))
);


--
-- Name: TABLE literature_reading_progress; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.literature_reading_progress IS '登录用户的文学作品阅读进度：按 (user_id, article_id) 保存当前章节、归一化滚动比例 [0, 1] 与更新时间。';


--
-- Name: lyrics_credit; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.lyrics_credit (
    id bigint NOT NULL,
    lyrics_id bigint NOT NULL,
    contributor_id bigint,
    credited_name character varying(200) NOT NULL,
    role character varying(24) NOT NULL,
    note character varying(200),
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_lyrics_credit_name CHECK ((length(btrim(regexp_replace((credited_name)::text, '\s+'::text, ' '::text, 'g'::text))) > 0)),
    CONSTRAINT ck_lyrics_credit_role CHECK (((role)::text = ANY ((ARRAY['AUTHOR'::character varying, 'ILLUSTRATOR'::character varying, 'COMPOSER'::character varying, 'ARRANGER'::character varying, 'PERFORMER'::character varying, 'LYRICIST'::character varying, 'TRANSLATOR'::character varying, 'VOICE_ACTOR'::character varying, 'DEVELOPER'::character varying, 'PUBLISHER'::character varying, 'SUBTITLER'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT lyrics_credit_position_check CHECK (("position" >= 0))
);


--
-- Name: TABLE lyrics_credit; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.lyrics_credit IS 'Multiple credits per lyric version, including co-translators.';


--
-- Name: lyrics_credit_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.lyrics_credit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.lyrics_credit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: media_asset; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_asset (
    id bigint NOT NULL,
    owner_id bigint NOT NULL,
    storage_location_code character varying(64) CONSTRAINT media_asset_storage_provider_not_null NOT NULL,
    bucket_name character varying(128) DEFAULT ''::character varying NOT NULL,
    storage_key character varying(1024) NOT NULL,
    original_filename character varying(255),
    media_kind character varying(24) NOT NULL,
    mime_type character varying(127) NOT NULL,
    byte_size bigint NOT NULL,
    sha256 character(64),
    width integer,
    height integer,
    duration_ms bigint,
    status character varying(24) DEFAULT 'UPLOADING'::character varying NOT NULL,
    metadata jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    provider_object_id character varying(255),
    publicly_readable boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_media_asset_dimensions CHECK ((((width IS NULL) OR (width > 0)) AND ((height IS NULL) OR (height > 0)))),
    CONSTRAINT ck_media_asset_duration CHECK (((duration_ms IS NULL) OR (duration_ms >= 0))),
    CONSTRAINT ck_media_asset_kind CHECK (((media_kind)::text = ANY (ARRAY[('IMAGE'::character varying)::text, ('VIDEO'::character varying)::text, ('AUDIO'::character varying)::text, ('SUBTITLE'::character varying)::text, ('LYRICS'::character varying)::text, ('ARCHIVE'::character varying)::text, ('DOCUMENT'::character varying)::text, ('OTHER'::character varying)::text]))),
    CONSTRAINT ck_media_asset_location_code CHECK (((storage_location_code)::text ~ '^[a-z][a-z0-9-]{1,62}$'::text)),
    CONSTRAINT ck_media_asset_metadata_object CHECK ((jsonb_typeof(metadata) = 'object'::text)),
    CONSTRAINT ck_media_asset_sha256 CHECK ((sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_media_asset_size CHECK ((byte_size >= 0)),
    CONSTRAINT ck_media_asset_status CHECK (((status)::text = ANY (ARRAY[('UPLOADING'::character varying)::text, ('PROCESSING'::character varying)::text, ('READY'::character varying)::text, ('FAILED'::character varying)::text, ('QUARANTINED'::character varying)::text, ('DELETED'::character varying)::text])))
);


--
-- Name: COLUMN media_asset.storage_location_code; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.media_asset.storage_location_code IS '文件所在的存储位置（system.storage_location.location_code）；legacy-remote 不是真实位置，表示旧站留在别的网站上的外链，storage_key 就是那个地址';


--
-- Name: COLUMN media_asset.publicly_readable; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.media_asset.publicly_readable IS '公开素材（头像、横幅、论坛与商城图片）：不挂在已发布作品下也允许任何查看者读取；作品素材仍按作品状态与分级判定';


--
-- Name: media_asset_deletion; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_asset_deletion (
    asset_id bigint NOT NULL,
    requested_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    completed_at timestamp with time zone,
    CONSTRAINT media_asset_deletion_attempts_check CHECK ((attempts >= 0))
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
-- Name: media_upload_part_lease; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_upload_part_lease (
    session_id uuid NOT NULL,
    operation_key character varying(32) NOT NULL,
    token uuid NOT NULL,
    lease_until timestamp with time zone NOT NULL
);


--
-- Name: TABLE media_upload_part_lease; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.media_upload_part_lease IS 'Active proxy operations; session row lock coordinates parallel parts with completion/cancellation.';


--
-- Name: media_upload_session; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_upload_session (
    session_id uuid NOT NULL,
    owner_id bigint NOT NULL,
    storage_location_code character varying(64) CONSTRAINT media_upload_session_storage_provider_not_null NOT NULL,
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
    provider_upload_id text,
    idempotency_key uuid,
    last_activity_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    aborted_at timestamp with time zone,
    failure_code character varying(64),
    purpose character varying(16) DEFAULT 'WORK'::character varying NOT NULL,
    CONSTRAINT ck_media_upload_aborted CHECK (((((status)::text = 'ABORTED'::text) AND (aborted_at IS NOT NULL)) OR ((status)::text <> 'ABORTED'::text))),
    CONSTRAINT ck_media_upload_completion CHECK (((((status)::text = 'COMPLETED'::text) AND (asset_id IS NOT NULL) AND (completed_at IS NOT NULL)) OR (((status)::text <> 'COMPLETED'::text) AND (asset_id IS NULL) AND (completed_at IS NULL)))),
    CONSTRAINT ck_media_upload_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_media_upload_kind CHECK (((media_kind)::text = ANY (ARRAY[('IMAGE'::character varying)::text, ('VIDEO'::character varying)::text, ('AUDIO'::character varying)::text, ('SUBTITLE'::character varying)::text, ('LYRICS'::character varying)::text, ('ARCHIVE'::character varying)::text, ('DOCUMENT'::character varying)::text, ('OTHER'::character varying)::text]))),
    CONSTRAINT ck_media_upload_location_code CHECK (((storage_location_code)::text ~ '^[a-z][a-z0-9-]{1,62}$'::text)),
    CONSTRAINT ck_media_upload_part_layout CHECK ((((upload_strategy IS NULL) AND (part_size IS NULL) AND (total_parts IS NULL)) OR (((upload_strategy)::text = ANY ((ARRAY['DIRECT_MULTIPART'::character varying, 'PROXY_MULTIPART'::character varying, 'MANAGED_MULTIPART'::character varying])::text[])) AND (part_size > 0) AND (total_parts > 0) AND (total_parts <= 10000) AND ((part_size * (total_parts - 1)) < expected_size) AND ((part_size * total_parts) >= expected_size)))),
    CONSTRAINT ck_media_upload_session_purpose CHECK (((purpose)::text = ANY ((ARRAY['WORK'::character varying, 'PUBLIC_IMAGE'::character varying, 'PRIVATE_IMAGE'::character varying])::text[]))),
    CONSTRAINT ck_media_upload_size CHECK ((expected_size > 0)),
    CONSTRAINT ck_media_upload_status CHECK (((status)::text = ANY ((ARRAY['CREATED'::character varying, 'UPLOADING'::character varying, 'UPLOADED'::character varying, 'COMPLETING'::character varying, 'COMPLETED'::character varying, 'EXPIRED'::character varying, 'FAILED'::character varying, 'ABORTED'::character varying])::text[])))
);


--
-- Name: COLUMN media_upload_session.storage_location_code; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.media_upload_session.storage_location_code IS '上传写入的存储位置（system.storage_location.location_code）';


--
-- Name: COLUMN media_upload_session.provider_upload_id; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.media_upload_session.provider_upload_id IS 'Opaque multipart upload identifier returned by the storage provider; must not be truncated';


--
-- Name: COLUMN media_upload_session.purpose; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.media_upload_session.purpose IS '上传用途：WORK 作品素材；PUBLIC_IMAGE 公开展示的站内小图（存好即公开素材）；PRIVATE_IMAGE 只给本人看的站内小图';


--
-- Name: media_upload_work; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.media_upload_work (
    session_id uuid NOT NULL,
    action character varying(16) NOT NULL,
    provider_object_id character varying(255),
    token uuid,
    lease_until timestamp with time zone,
    available_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    cleanup_until timestamp with time zone,
    attempts integer DEFAULT 0 NOT NULL,
    last_error character varying(64),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_media_work_lease CHECK (((token IS NULL) = (lease_until IS NULL))),
    CONSTRAINT media_upload_work_action_check CHECK (((action)::text = ANY ((ARRAY['COMPLETE'::character varying, 'CLEANUP'::character varying, 'CONFIRM'::character varying])::text[]))),
    CONSTRAINT media_upload_work_attempts_check CHECK ((attempts >= 0))
);


--
-- Name: TABLE media_upload_work; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.media_upload_work IS 'Durable media completion and compensation. Token fences stale executors; retry state survives process failure.';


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
-- Name: COLUMN music_article.album_artist; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.music_article.album_artist IS 'Authoritative free-text album credit during transition; projected to article_credit source ALBUM_ARTIST. Not necessarily a performer.';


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
    CONSTRAINT ck_music_lyrics_format CHECK (((lyrics_format)::text = ANY ((ARRAY['PLAIN'::character varying, 'LRC'::character varying])::text[]))),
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
-- Name: COLUMN music_track.artist; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.music_track.artist IS 'Authoritative free-text track credit during transition; projected to track_credit source TRACK_ARTIST.';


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
-- Name: site_media_reference; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.site_media_reference (
    source_kind character varying(128) NOT NULL,
    source_id character varying(255) NOT NULL,
    asset_id bigint NOT NULL
);


--
-- Name: subtitle_credit; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.subtitle_credit (
    id bigint NOT NULL,
    subtitle_id bigint NOT NULL,
    contributor_id bigint,
    credited_name character varying(200) NOT NULL,
    role character varying(24) NOT NULL,
    note character varying(200),
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_subtitle_credit_name CHECK ((length(btrim(regexp_replace((credited_name)::text, '\s+'::text, ' '::text, 'g'::text))) > 0)),
    CONSTRAINT ck_subtitle_credit_role CHECK (((role)::text = ANY ((ARRAY['AUTHOR'::character varying, 'ILLUSTRATOR'::character varying, 'COMPOSER'::character varying, 'ARRANGER'::character varying, 'PERFORMER'::character varying, 'LYRICIST'::character varying, 'TRANSLATOR'::character varying, 'VOICE_ACTOR'::character varying, 'DEVELOPER'::character varying, 'PUBLISHER'::character varying, 'SUBTITLER'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT subtitle_credit_position_check CHECK (("position" >= 0))
);


--
-- Name: TABLE subtitle_credit; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.subtitle_credit IS 'Multiple credits per subtitle version, including translators and subtitlers.';


--
-- Name: subtitle_credit_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.subtitle_credit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.subtitle_credit_id_seq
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
    usage_count integer DEFAULT 0 NOT NULL,
    alias_count integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_content_tag_alias_count CHECK ((alias_count >= 0)),
    CONSTRAINT ck_content_tag_usage_count CHECK ((usage_count >= 0)),
    CONSTRAINT ck_tag_name CHECK (((length(btrim((name)::text)) > 0) AND (length(btrim((normalized_name)::text)) > 0)))
);


--
-- Name: tag_alias; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.tag_alias (
    tag_id bigint NOT NULL,
    canonical_tag_id bigint NOT NULL,
    created_by bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_tag_alias_not_self CHECK ((tag_id <> canonical_tag_id))
);


--
-- Name: TABLE tag_alias; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.tag_alias IS '标签别名：tag_id 是别名，写入作品标签时换成 canonical_tag_id；合并时已把挂别名的作品改挂规范标签';


--
-- Name: COLUMN tag_alias.created_by; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.tag_alias.created_by IS '做合并的管理员；账号删除后置空，别名照常生效';


--
-- Name: tag_alias_exclusion; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.tag_alias_exclusion (
    tag_low_id bigint NOT NULL,
    tag_high_id bigint NOT NULL,
    created_by bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_tag_alias_exclusion_order CHECK ((tag_low_id < tag_high_id))
);


--
-- Name: TABLE tag_alias_exclusion; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.tag_alias_exclusion IS '标签同义词候选排除表：人工标记非同义关系后，同义词推荐算法不再重复提示该标签对';


--
-- Name: COLUMN tag_alias_exclusion.created_by; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON COLUMN content.tag_alias_exclusion.created_by IS '标记排除的编辑或管理员；账号删除后置空，排除规则照常生效';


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
-- Name: taxonomy_term; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.taxonomy_term (
    id bigint NOT NULL,
    term_key character varying(64) NOT NULL,
    name_zh character varying(100) NOT NULL,
    name_en character varying(100) NOT NULL,
    description character varying(1000),
    parent_id bigint,
    active boolean DEFAULT true NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    article_type character varying(16) NOT NULL,
    icon character varying(128),
    CONSTRAINT ck_content_taxonomy_term_icon CHECK (((icon IS NULL) OR ((icon)::text ~ '^i-[a-z0-9-]+$'::text))),
    CONSTRAINT ck_taxonomy_term_key CHECK (((term_key)::text ~ '^[a-z0-9]+([_-][a-z0-9]+)*$'::text)),
    CONSTRAINT ck_taxonomy_term_position CHECK (("position" >= 0)),
    CONSTRAINT ck_taxonomy_term_type CHECK (((article_type)::text = ANY ((ARRAY['VIDEO'::character varying, 'MUSIC'::character varying, 'LITERATURE'::character varying, 'GAME'::character varying, 'GALLERY'::character varying])::text[])))
);


--
-- Name: TABLE taxonomy_term; Type: COMMENT; Schema: content; Owner: -
--

COMMENT ON TABLE content.taxonomy_term IS 'Two-level hierarchical work categories directly scoped to one fixed article_type (VIDEO, MUSIC, LITERATURE, GAME, GALLERY).';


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
-- Name: track_credit; Type: TABLE; Schema: content; Owner: -
--

CREATE TABLE content.track_credit (
    id bigint NOT NULL,
    track_id bigint NOT NULL,
    contributor_id bigint,
    credited_name character varying(200) NOT NULL,
    role character varying(24) NOT NULL,
    note character varying(200),
    source_field character varying(24) DEFAULT 'MANUAL'::character varying NOT NULL,
    "position" integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_track_credit_name CHECK ((length(btrim(regexp_replace((credited_name)::text, '\s+'::text, ' '::text, 'g'::text))) > 0)),
    CONSTRAINT ck_track_credit_role CHECK (((role)::text = ANY ((ARRAY['AUTHOR'::character varying, 'ILLUSTRATOR'::character varying, 'COMPOSER'::character varying, 'ARRANGER'::character varying, 'PERFORMER'::character varying, 'LYRICIST'::character varying, 'TRANSLATOR'::character varying, 'VOICE_ACTOR'::character varying, 'DEVELOPER'::character varying, 'PUBLISHER'::character varying, 'SUBTITLER'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_track_credit_source CHECK ((((source_field)::text = 'MANUAL'::text) OR (((source_field)::text = 'TRACK_ARTIST'::text) AND (contributor_id IS NULL) AND ((role)::text = 'OTHER'::text)))),
    CONSTRAINT track_credit_position_check CHECK (("position" >= 0))
);


--
-- Name: track_credit_id_seq; Type: SEQUENCE; Schema: content; Owner: -
--

ALTER TABLE content.track_credit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME content.track_credit_id_seq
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
    CONSTRAINT ck_video_subtitle_format CHECK (((subtitle_format)::text = ANY ((ARRAY['VTT'::character varying, 'SRT'::character varying, 'ASS'::character varying, 'SSA'::character varying])::text[]))),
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
-- Name: catalog_item; Type: TABLE; Schema: decoration; Owner: -
--

CREATE TABLE decoration.catalog_item (
    id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    name character varying(40) NOT NULL,
    description character varying(200),
    image_url character varying(500),
    title_text character varying(12),
    color character varying(7),
    price_points bigint,
    price_amount numeric(19,2),
    duration_days integer,
    listed boolean DEFAULT false NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_catalog_item_color CHECK (((color IS NULL) OR ((color)::text ~ '^#[0-9a-f]{6}$'::text))),
    CONSTRAINT ck_catalog_item_duration CHECK (((duration_days IS NULL) OR ((duration_days >= 1) AND (duration_days <= 3650)))),
    CONSTRAINT ck_catalog_item_image_url CHECK (((image_url IS NULL) OR ((image_url)::text ~ '^https://[^[:space:]/@]+/'::text) OR ((image_url)::text ~ '^/api/v1/media/[1-9][0-9]{0,17}/content$'::text))),
    CONSTRAINT ck_catalog_item_kind CHECK (((kind)::text = ANY ((ARRAY['AVATAR_FRAME'::character varying, 'USER_TITLE'::character varying])::text[]))),
    CONSTRAINT ck_catalog_item_look CHECK (((((kind)::text = 'AVATAR_FRAME'::text) AND (image_url IS NOT NULL) AND (title_text IS NULL) AND (color IS NULL)) OR (((kind)::text = 'USER_TITLE'::text) AND (image_url IS NULL) AND (title_text IS NOT NULL) AND (color IS NOT NULL)))),
    CONSTRAINT ck_catalog_item_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_catalog_item_price CHECK ((((price_points IS NOT NULL) OR (price_amount IS NOT NULL)) AND ((price_points IS NULL) OR (price_points > 0)) AND ((price_amount IS NULL) OR (price_amount > (0)::numeric)))),
    CONSTRAINT ck_catalog_item_sort_order CHECK ((sort_order >= 0)),
    CONSTRAINT ck_catalog_item_title_text CHECK (((title_text IS NULL) OR (length(btrim((title_text)::text)) > 0)))
);


--
-- Name: TABLE catalog_item; Type: COMMENT; Schema: decoration; Owner: -
--

COMMENT ON TABLE decoration.catalog_item IS 'Decorations sold by the platform: avatar frames and user titles. Kind is immutable once created.';


--
-- Name: catalog_item_id_seq; Type: SEQUENCE; Schema: decoration; Owner: -
--

ALTER TABLE decoration.catalog_item ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME decoration.catalog_item_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: equipped_item; Type: TABLE; Schema: decoration; Owner: -
--

CREATE TABLE decoration.equipped_item (
    user_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    item_id bigint NOT NULL,
    equipped_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE equipped_item; Type: COMMENT; Schema: decoration; Owner: -
--

COMMENT ON TABLE decoration.equipped_item IS 'The decoration a user wears in each slot. An expired decoration stays here but is not shown until renewed.';


--
-- Name: owned_item; Type: TABLE; Schema: decoration; Owner: -
--

CREATE TABLE decoration.owned_item (
    user_id bigint NOT NULL,
    item_id bigint NOT NULL,
    acquired_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_owned_item_expiry CHECK (((expires_at IS NULL) OR (expires_at > acquired_at)))
);


--
-- Name: TABLE owned_item; Type: COMMENT; Schema: decoration; Owner: -
--

COMMENT ON TABLE decoration.owned_item IS 'Decorations a user owns. Expired time-limited rows are kept so a renewal extends from the later of expiry and now.';


--
-- Name: purchase; Type: TABLE; Schema: decoration; Owner: -
--

CREATE TABLE decoration.purchase (
    id bigint NOT NULL,
    purchase_no character varying(32) NOT NULL,
    user_id bigint NOT NULL,
    item_id bigint NOT NULL,
    payment_method character varying(16) NOT NULL,
    paid_points bigint,
    paid_amount numeric(19,2),
    duration_days integer,
    expires_at timestamp with time zone,
    idempotency_key character varying(80) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_purchase_duration CHECK (((duration_days IS NULL) OR ((duration_days >= 1) AND (duration_days <= 3650)))),
    CONSTRAINT ck_purchase_idempotency_key CHECK ((length(btrim((idempotency_key)::text)) > 0)),
    CONSTRAINT ck_purchase_paid CHECK (((((payment_method)::text = 'POINTS'::text) AND (paid_points IS NOT NULL) AND (paid_points > 0) AND (paid_amount IS NULL)) OR (((payment_method)::text = 'BALANCE'::text) AND (paid_amount IS NOT NULL) AND (paid_amount > (0)::numeric) AND (paid_points IS NULL))))
);


--
-- Name: TABLE purchase; Type: COMMENT; Schema: decoration; Owner: -
--

COMMENT ON TABLE decoration.purchase IS 'Insert-only purchase records of decorations, paid from the wallet. purchase_no is the wallet entry business key.';


--
-- Name: purchase_id_seq; Type: SEQUENCE; Schema: decoration; Owner: -
--

ALTER TABLE decoration.purchase ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME decoration.purchase_id_seq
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
    CONSTRAINT ck_forum_board_post_access CHECK (((post_access)::text = ANY ((ARRAY['ALL'::character varying, 'SIGNIN'::character varying, 'VIP'::character varying, 'MODERATOR'::character varying])::text[]))),
    CONSTRAINT ck_forum_board_slug CHECK (((slug)::text ~ '^[a-z][a-z0-9-]{1,62}$'::text)),
    CONSTRAINT ck_forum_board_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'HIDDEN'::character varying])::text[]))),
    CONSTRAINT ck_forum_board_view_access CHECK (((view_access)::text = ANY ((ARRAY['PUBLIC'::character varying, 'SIGNIN'::character varying, 'VIP'::character varying])::text[])))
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
-- Name: home_highlight; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.home_highlight (
    "position" smallint NOT NULL,
    topic_id bigint,
    recommendation character varying(160) DEFAULT ''::character varying NOT NULL,
    enabled boolean DEFAULT false NOT NULL,
    starts_at timestamp with time zone,
    ends_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    updated_by bigint,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_home_highlight_window CHECK (((starts_at IS NULL) OR (ends_at IS NULL) OR (ends_at > starts_at))),
    CONSTRAINT home_highlight_position_check CHECK ((("position" >= 1) AND ("position" <= 5))),
    CONSTRAINT home_highlight_version_check CHECK ((version >= 0))
);


--
-- Name: TABLE home_highlight; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.home_highlight IS '论坛首页的五个独立运营展示位；不改变帖子精华、置顶或阅读权限。';


--
-- Name: COLUMN home_highlight."position"; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.home_highlight."position" IS '展示顺序。固定五行按此顺序锁定，保证整组编辑及交换位置的原子性。';


--
-- Name: COLUMN home_highlight.version; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.home_highlight.version IS '整组保存时逐行核验的乐观锁版本，防止覆盖其他编辑的修改。';


--
-- Name: hot_score_refresh; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.hot_score_refresh (
    singleton smallint NOT NULL,
    cursor_id bigint DEFAULT 0 NOT NULL,
    peak numeric DEFAULT 10 NOT NULL,
    score_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    next_run_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT hot_score_refresh_cursor_id_check CHECK ((cursor_id >= 0)),
    CONSTRAINT hot_score_refresh_singleton_check CHECK ((singleton = 1))
);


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
    CONSTRAINT ck_forum_moderation_target CHECK (((target_type)::text = ANY ((ARRAY['TOPIC'::character varying, 'REPLY'::character varying, 'BOARD'::character varying, 'CATEGORY'::character varying, 'TAG'::character varying])::text[])))
);


--
-- Name: TABLE moderation_event; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.moderation_event IS '论坛管理端处置审计。与状态变更同事务写入。';


--
-- Name: COLUMN moderation_event.target_type; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.moderation_event.target_type IS '处置目标类型：TOPIC 帖子 / REPLY 回复 / BOARD 版块 / CATEGORY 版块分类 / TAG 话题与标签';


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
    CONSTRAINT ck_forum_moderator_application_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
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
    CONSTRAINT ck_forum_poll_kind CHECK (((kind)::text = ANY ((ARRAY['SINGLE'::character varying, 'MULTIPLE'::character varying, 'PK'::character varying])::text[]))),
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
    edited_at timestamp with time zone,
    CONSTRAINT ck_forum_reply_content CHECK (((length(content_html) >= 1) AND (length(content_html) <= 50000))),
    CONSTRAINT ck_forum_reply_floor CHECK (((parent_reply_id IS NULL) = (floor_no IS NOT NULL))),
    CONSTRAINT ck_forum_reply_status CHECK (((status)::text = ANY ((ARRAY['PUBLISHED'::character varying, 'HIDDEN'::character varying, 'DELETED'::character varying])::text[])))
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
-- Name: subject_discovery_summary; Type: TABLE; Schema: forum; Owner: -
--

CREATE TABLE forum.subject_discovery_summary (
    tag_id bigint NOT NULL,
    visibility_tier character varying(16) NOT NULL,
    post_count bigint DEFAULT 0 NOT NULL,
    hot_score_sum bigint DEFAULT 0 NOT NULL,
    last_reply_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_forum_subject_discovery_summary_hot_score_sum CHECK ((hot_score_sum >= 0)),
    CONSTRAINT ck_forum_subject_discovery_summary_post_count CHECK ((post_count >= 0)),
    CONSTRAINT ck_forum_subject_discovery_summary_tier CHECK (((visibility_tier)::text = ANY ((ARRAY['PUBLIC'::character varying, 'SIGNIN'::character varying, 'VIP'::character varying])::text[])))
);


--
-- Name: TABLE subject_discovery_summary; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.subject_discovery_summary IS '物化的论坛话题发现汇总表：按 PUBLIC/SIGNIN/VIP 可见层级预聚合有效帖数、热度总和与最近回复时间，由定时任务刷新，避免发现页与检索每次扫描 forum.topic。';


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
    pinned boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_forum_tag_kind CHECK (((kind)::text = ANY ((ARRAY['TOPIC'::character varying, 'TAG'::character varying])::text[]))),
    CONSTRAINT ck_forum_tag_name CHECK (((length(btrim((name)::text)) >= 1) AND (length(btrim((name)::text)) <= 24))),
    CONSTRAINT ck_forum_tag_pinned_kind CHECK (((NOT pinned) OR ((kind)::text = 'TOPIC'::text))),
    CONSTRAINT ck_forum_tag_usage CHECK ((usage_count >= 0))
);


--
-- Name: TABLE tag; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.tag IS '论坛话题（TOPIC，一帖至多一个）与标签（TAG，一帖至多五个）；usage_count 由写路径维护。';


--
-- Name: COLUMN tag.pinned; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.tag.pinned IS '官方置顶推荐标记（仅 kind = TOPIC 允许为 true；开启后即使 0 帖也可在话题榜与发帖选择器顶部冷启动露出）';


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
    search_text text DEFAULT ''::text NOT NULL,
    published_at timestamp with time zone,
    preview_images text[] DEFAULT '{}'::text[] NOT NULL,
    CONSTRAINT ck_forum_topic_content CHECK (((length(content_html) >= 1) AND (length(content_html) <= 300000))),
    CONSTRAINT ck_forum_topic_favorite_count CHECK ((favorite_count >= 0)),
    CONSTRAINT ck_forum_topic_pinned CHECK (((pinned_scope)::text = ANY ((ARRAY['NONE'::character varying, 'BOARD'::character varying, 'GLOBAL'::character varying])::text[]))),
    CONSTRAINT ck_forum_topic_preview_images CHECK ((cardinality(preview_images) <= 9)),
    CONSTRAINT ck_forum_topic_published_at CHECK ((((status)::text <> 'PUBLISHED'::text) OR (published_at IS NOT NULL))),
    CONSTRAINT ck_forum_topic_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'PENDING'::character varying, 'REJECTED'::character varying, 'DELETED'::character varying])::text[]))),
    CONSTRAINT ck_forum_topic_title CHECK (((length(btrim((title)::text)) >= 2) AND (length(btrim((title)::text)) <= 120))),
    CONSTRAINT ck_forum_topic_type CHECK (((type)::text = ANY ((ARRAY['DISCUSSION'::character varying, 'QUESTION'::character varying])::text[]))),
    CONSTRAINT ck_forum_topic_view_access CHECK (((view_access)::text = ANY ((ARRAY['PUBLIC'::character varying, 'SIGNIN'::character varying, 'REPLY'::character varying, 'VIP'::character varying])::text[])))
);


--
-- Name: TABLE topic; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON TABLE forum.topic IS '论坛主题帖。content_html 为服务端净化后的富文本；floor_counter 是主楼楼层取号器。';


--
-- Name: COLUMN topic.last_reply_user_id; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.topic.last_reply_user_id IS 'Derived author of the latest published reply, ordered by created_at and id; null when no published replies remain.';


--
-- Name: COLUMN topic.hot_score; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.topic.hot_score IS '热度排序值 = 静态互动分（浏览/收藏/回复/点赞/评分加权）+ 随时间衰减的新帖加成；由 ForumTopicService 每 10 分钟重算，发帖/回帖/评分时会即时刷新单帖。';


--
-- Name: COLUMN topic.search_text; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.topic.search_text IS 'Rebuildable plain-text search projection; div[data-hide] content excluded';


--
-- Name: COLUMN topic.preview_images; Type: COMMENT; Schema: forum; Owner: -
--

COMMENT ON COLUMN forum.topic.preview_images IS 'Rebuildable listing projection: first 9 distinct image sources outside div[data-hide]';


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
-- Name: api_application; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.api_application (
    id uuid NOT NULL,
    owner_id bigint NOT NULL,
    name character varying(80) NOT NULL,
    secret_hash bytea,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT api_application_name_check CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT api_application_secret_hash_check CHECK ((octet_length(secret_hash) = 32))
);


--
-- Name: api_application_redirect_uri; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.api_application_redirect_uri (
    application_id uuid NOT NULL,
    "position" integer NOT NULL,
    redirect_uri character varying(512) NOT NULL,
    CONSTRAINT api_application_redirect_uri_position_check CHECK ((("position" >= 0) AND ("position" < 10))),
    CONSTRAINT api_application_redirect_uri_redirect_uri_check CHECK (((length(btrim((redirect_uri)::text)) > 0) AND (POSITION(('#'::text) IN (redirect_uri)) = 0)))
);


--
-- Name: TABLE api_application_redirect_uri; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.api_application_redirect_uri IS 'OAuth 2.0 应用登记的精确回调地址白名单（禁止 fragment，防开放重定向）。';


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
    client_channel character varying(16) DEFAULT 'WEB'::character varying NOT NULL,
    application_id uuid,
    CONSTRAINT auth_session_client_channel_check CHECK (((client_channel)::text = ANY ((ARRAY['WEB'::character varying, 'NATIVE'::character varying])::text[]))),
    CONSTRAINT ck_auth_session_application_channel CHECK (((application_id IS NULL) OR ((client_channel)::text = 'NATIVE'::text))),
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
    CONSTRAINT ck_content_access_pass_method CHECK (((method)::text = ANY ((ARRAY['LEGACY_VIP'::character varying, 'ADMIN_GRANT'::character varying, 'PURCHASE'::character varying])::text[]))),
    CONSTRAINT ck_content_access_pass_rating CHECK (((max_rating)::text = ANY ((ARRAY['TEEN'::character varying, 'ADULT'::character varying])::text[]))),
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
-- Name: content_access_pass_plan; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.content_access_pass_plan (
    id bigint NOT NULL,
    name character varying(40) NOT NULL,
    description character varying(200),
    max_rating character varying(16) NOT NULL,
    duration_days integer,
    price_points bigint,
    price_amount numeric(19,2),
    listed boolean DEFAULT false NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_content_access_pass_plan_catalogue CHECK (((NOT listed) OR (((max_rating)::text = ANY ((ARRAY['TEEN'::character varying, 'ADULT'::character varying])::text[])) AND ((duration_days IS NULL) OR ((duration_days >= 1) AND (duration_days <= 3650)))))),
    CONSTRAINT ck_content_access_pass_plan_duration CHECK (((duration_days IS NULL) OR ((duration_days >= 1) AND (duration_days <= 3650)))),
    CONSTRAINT ck_content_access_pass_plan_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_content_access_pass_plan_price CHECK ((((price_points IS NOT NULL) OR (price_amount IS NOT NULL)) AND ((price_points IS NULL) OR (price_points > 0)) AND ((price_amount IS NULL) OR (price_amount > (0)::numeric)))),
    CONSTRAINT ck_content_access_pass_plan_rating CHECK (((max_rating)::text = ANY ((ARRAY['TEEN'::character varying, 'ADULT'::character varying])::text[]))),
    CONSTRAINT ck_content_access_pass_plan_sort_order CHECK ((sort_order >= 0))
);


--
-- Name: TABLE content_access_pass_plan; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.content_access_pass_plan IS '内容与会员通行证套餐目录：支持 TEEN（全年龄会员权益）与 ADULT（成人分级及会员权益），时长支持永久或 1–3650 天。';


--
-- Name: content_access_pass_plan_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.content_access_pass_plan ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.content_access_pass_plan_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: content_access_pass_purchase; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.content_access_pass_purchase (
    id bigint NOT NULL,
    purchase_no character varying(100) NOT NULL,
    user_id bigint NOT NULL,
    plan_id bigint,
    max_rating character varying(16) NOT NULL,
    duration_days integer,
    payment_method character varying(16) NOT NULL,
    paid_points bigint,
    paid_amount numeric(19,2),
    pass_change character varying(16) NOT NULL,
    expires_at timestamp with time zone,
    age_attested boolean DEFAULT false,
    idempotency_key character varying(80) NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    plan_name character varying(80) NOT NULL,
    expiry_known boolean DEFAULT true NOT NULL,
    import_batch_id character varying(80),
    CONSTRAINT ck_content_access_pass_purchase_age CHECK ((((max_rating)::text = 'TEEN'::text) OR (age_attested IS TRUE) OR ((import_batch_id IS NOT NULL) AND (age_attested IS NULL)))),
    CONSTRAINT ck_content_access_pass_purchase_change CHECK (((pass_change)::text = ANY ((ARRAY['GRANT'::character varying, 'EXTEND'::character varying, 'UPGRADE'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_content_access_pass_purchase_duration CHECK (((duration_days IS NULL) OR ((duration_days >= 1) AND (duration_days <= 3650)))),
    CONSTRAINT ck_content_access_pass_purchase_evidence CHECK (((import_batch_id IS NOT NULL) OR ((plan_id IS NOT NULL) AND expiry_known AND (age_attested IS NOT NULL) AND ((payment_method)::text = ANY ((ARRAY['POINTS'::character varying, 'BALANCE'::character varying])::text[])) AND ((pass_change)::text <> 'UNKNOWN'::text)))),
    CONSTRAINT ck_content_access_pass_purchase_expiry CHECK ((expiry_known OR (expires_at IS NULL))),
    CONSTRAINT ck_content_access_pass_purchase_key CHECK ((length(btrim((idempotency_key)::text)) > 0)),
    CONSTRAINT ck_content_access_pass_purchase_name CHECK ((length(btrim((plan_name)::text)) > 0)),
    CONSTRAINT ck_content_access_pass_purchase_paid CHECK (((((payment_method)::text = 'POINTS'::text) AND (paid_points IS NOT NULL) AND (paid_points > 0) AND (paid_amount IS NULL)) OR (((payment_method)::text = 'BALANCE'::text) AND (paid_amount IS NOT NULL) AND (paid_amount > (0)::numeric) AND (paid_points IS NULL)) OR (((payment_method)::text = 'REDEMPTION'::text) AND (paid_amount IS NULL) AND (paid_points IS NULL) AND (import_batch_id IS NOT NULL)))),
    CONSTRAINT ck_content_access_pass_purchase_rating CHECK (((max_rating)::text = ANY ((ARRAY['TEEN'::character varying, 'ADULT'::character varying])::text[])))
);


--
-- Name: TABLE content_access_pass_purchase; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.content_access_pass_purchase IS 'Insert-only purchases of content access passes, paid from the wallet. purchase_no is the wallet entry business key.';


--
-- Name: COLUMN content_access_pass_purchase.age_attested; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.content_access_pass_purchase.age_attested IS 'NULL means the imported record has no age declaration evidence; it must not be rewritten as true.';


--
-- Name: COLUMN content_access_pass_purchase.plan_name; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.content_access_pass_purchase.plan_name IS 'Plan title at purchase time. Immutable transaction snapshot, independent of later catalog edits.';


--
-- Name: COLUMN content_access_pass_purchase.expiry_known; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.content_access_pass_purchase.expiry_known IS 'Distinguishes an unknown historical expiry from a known permanent entitlement. Purchases never re-grant access during import.';


--
-- Name: content_access_pass_purchase_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.content_access_pass_purchase ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.content_access_pass_purchase_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: email_verification; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.email_verification (
    id bigint NOT NULL,
    purpose character varying(16) NOT NULL,
    email_normalized character varying(254) NOT NULL,
    user_id bigint,
    code_digest character(64) NOT NULL,
    attempts smallint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    CONSTRAINT ck_email_verification_attempts CHECK ((attempts >= 0)),
    CONSTRAINT ck_email_verification_digest CHECK ((code_digest ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_email_verification_email CHECK ((((email_normalized)::text <> ''::text) AND ((email_normalized)::text = lower(btrim((email_normalized)::text))))),
    CONSTRAINT ck_email_verification_owner CHECK ((((purpose)::text = 'REGISTER'::text) = (user_id IS NULL))),
    CONSTRAINT ck_email_verification_purpose CHECK (((purpose)::text = ANY ((ARRAY['REGISTER'::character varying, 'RESET_PASSWORD'::character varying, 'CHANGE_EMAIL'::character varying])::text[]))),
    CONSTRAINT ck_email_verification_window CHECK ((expires_at > created_at))
);


--
-- Name: TABLE email_verification; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.email_verification IS '发到邮箱的验证码：注册、找回密码、更换邮箱；每个用途、邮箱、账号只留最新一张';


--
-- Name: COLUMN email_verification.code_digest; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.email_verification.code_digest IS 'HMAC-SHA256(服务端密钥, 用途 + 邮箱 + 账号 + 验证码) 的十六进制';


--
-- Name: COLUMN email_verification.attempts; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.email_verification.attempts IS '填错的次数，到上限后这张验证码作废';


--
-- Name: email_verification_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.email_verification ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME identity.email_verification_id_seq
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
-- Name: oauth_authorization_code; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.oauth_authorization_code (
    code_hash bytea NOT NULL,
    application_id uuid NOT NULL,
    user_id bigint NOT NULL,
    redirect_uri character varying(512) NOT NULL,
    code_challenge character varying(128) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT oauth_authorization_code_code_challenge_check CHECK (((code_challenge)::text ~ '^[A-Za-z0-9_-]{43,128}$'::text)),
    CONSTRAINT oauth_authorization_code_code_hash_check CHECK ((octet_length(code_hash) = 32)),
    CONSTRAINT oauth_authorization_code_redirect_uri_check CHECK (((length(btrim((redirect_uri)::text)) > 0) AND (POSITION(('#'::text) IN (redirect_uri)) = 0)))
);


--
-- Name: TABLE oauth_authorization_code; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.oauth_authorization_code IS '一次性 OAuth 2.0 授权码摘要表（强制绑定 PKCE S256 code_challenge，5 分钟过期）。';


--
-- Name: oauth_user_grant; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.oauth_user_grant (
    user_id bigint NOT NULL,
    application_id uuid NOT NULL,
    authorized_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    last_used_at timestamp with time zone
);


--
-- Name: TABLE oauth_user_grant; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.oauth_user_grant IS '用户对 OAuth 2.0 应用的授权同意记录；撤销时同步终止该应用下所有活跃会话。';


--
-- Name: personal_access_token; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.personal_access_token (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    session_id bigint NOT NULL,
    name character varying(80) NOT NULL,
    token_prefix character varying(16) NOT NULL,
    token_hash bytea NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    last_used_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT personal_access_token_name_check CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT personal_access_token_token_hash_check CHECK ((octet_length(token_hash) = 32)),
    CONSTRAINT personal_access_token_token_prefix_check CHECK (((token_prefix)::text ~ '^efp_[A-Za-z0-9_-]{8}$'::text))
);


--
-- Name: TABLE personal_access_token; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.personal_access_token IS '用户自签发的个人访问令牌（仅存 SHA-256 摘要，底层关联 NATIVE 会话以统一鉴权与吊销）。';


--
-- Name: personal_access_token_id_seq; Type: SEQUENCE; Schema: identity; Owner: -
--

ALTER TABLE identity.personal_access_token ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME identity.personal_access_token_id_seq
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
    CONSTRAINT ck_tb_user_role CHECK (((role IS NULL) OR ((role)::text = ANY ((ARRAY['USER'::character varying, 'EDITOR'::character varying, 'MERCHANT'::character varying, 'ADMIN'::character varying, 'VIP'::character varying])::text[])))),
    CONSTRAINT ck_user_account_email_length CHECK (((email_normalized IS NULL) OR (char_length((email_normalized)::text) <= 254))),
    CONSTRAINT ck_user_account_status CHECK ((status = ANY (ARRAY[0, 1, 2]))),
    CONSTRAINT ck_user_account_username_length CHECK (((char_length((username_normalized)::text) >= 1) AND (char_length((username_normalized)::text) <= 64)))
);


--
-- Name: COLUMN user_account.status; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.user_account.status IS '0 = 封禁（不能登录，名下内容对别人屏蔽）；1 = 正常；2 = 系统占位（不对应真人，不能登录，名下内容照常展示）';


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
-- Name: user_block; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.user_block (
    blocker_id bigint NOT NULL,
    blocked_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_user_block_not_self CHECK ((blocker_id <> blocked_id))
);


--
-- Name: TABLE user_block; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.user_block IS '用户拉黑关系表：任意一方拉黑后阻断双向私信骚扰。';


--
-- Name: user_follow; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.user_follow (
    id bigint NOT NULL,
    follower_id bigint NOT NULL,
    following_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP CONSTRAINT user_follow_create_time_not_null NOT NULL,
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
-- Name: user_privacy_settings; Type: TABLE; Schema: identity; Owner: -
--

CREATE TABLE identity.user_privacy_settings (
    user_id bigint NOT NULL,
    following_list_public boolean DEFAULT true NOT NULL,
    follower_list_public boolean DEFAULT true NOT NULL,
    birthday_public boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    direct_message_policy character varying(16) DEFAULT 'ALL'::character varying NOT NULL,
    CONSTRAINT ck_user_privacy_dm_policy CHECK (((direct_message_policy)::text = ANY ((ARRAY['ALL'::character varying, 'FOLLOWING_ONLY'::character varying, 'MUTUAL_FOLLOW'::character varying, 'NONE'::character varying])::text[])))
);


--
-- Name: TABLE user_privacy_settings; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON TABLE identity.user_privacy_settings IS 'Public profile and social-list preferences; absent rows use the declared defaults';


--
-- Name: COLUMN user_privacy_settings.birthday_public; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.user_privacy_settings.birthday_public IS 'Expose birthday month and day only; never the birth year';


--
-- Name: COLUMN user_privacy_settings.direct_message_policy; Type: COMMENT; Schema: identity; Owner: -
--

COMMENT ON COLUMN identity.user_privacy_settings.direct_message_policy IS '私信接收范围策略：ALL（所有人）、FOLLOWING_ONLY（我关注的人或已有会话）、MUTUAL_FOLLOW（互相关注好友）、NONE（仅站务通知）。';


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
    deleted_by bigint,
    deleted_at timestamp with time zone,
    delete_reason character varying(500),
    guest_author_name character varying(64),
    guest_reply_to_name character varying(64),
    pinned boolean DEFAULT false NOT NULL,
    pinned_at timestamp with time zone,
    edited_at timestamp with time zone,
    CONSTRAINT ck_comment_content CHECK ((length(btrim((content_text)::text)) > 0)),
    CONSTRAINT ck_comment_deletion CHECK ((((status)::text = 'DELETED'::text) OR ((deleted_by IS NULL) AND (deleted_at IS NULL) AND (delete_reason IS NULL)))),
    CONSTRAINT ck_comment_guest_author_name CHECK (((guest_author_name IS NULL) OR (length(btrim((guest_author_name)::text)) > 0))),
    CONSTRAINT ck_comment_guest_reply_to_name CHECK (((guest_reply_to_name IS NULL) OR (length(btrim((guest_reply_to_name)::text)) > 0))),
    CONSTRAINT ck_comment_like_count CHECK ((like_count >= 0)),
    CONSTRAINT ck_comment_mentions CHECK ((cardinality(mention_user_ids) <= 10)),
    CONSTRAINT ck_comment_pin_root_only CHECK (((NOT pinned) OR (parent_id IS NULL))),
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
-- Name: COLUMN comment.deleted_by; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.deleted_by IS '删除这条评论的审核员；删根评论时它下面的回复记同一人';


--
-- Name: COLUMN comment.delete_reason; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.delete_reason IS '写给评论作者的删除原因，随站内通知发出';


--
-- Name: COLUMN comment.guest_author_name; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.guest_author_name IS 'Display attribution of a guest-authored comment; never a login identity or authorization subject.';


--
-- Name: COLUMN comment.guest_reply_to_name; Type: COMMENT; Schema: interaction; Owner: -
--

COMMENT ON COLUMN interaction.comment.guest_reply_to_name IS 'Name of the guest being addressed when reply_to_user_id identifies a shared system account.';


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
-- Name: chat_conversation_summary; Type: TABLE; Schema: message; Owner: -
--

CREATE TABLE message.chat_conversation_summary (
    user_id bigint NOT NULL,
    peer_id bigint NOT NULL,
    last_message_id bigint NOT NULL,
    hidden_at timestamp with time zone,
    CONSTRAINT ck_chat_conversation_summary_participants CHECK ((user_id <> peer_id))
);


--
-- Name: TABLE chat_conversation_summary; Type: COMMENT; Schema: message; Owner: -
--

COMMENT ON TABLE message.chat_conversation_summary IS '按用户维护的私信会话摘要投影表：记录每个对话方的最新消息 ID，供会话列表走索引分页。';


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
    client_id character varying(64),
    media_asset_id bigint,
    recalled_at timestamp with time zone,
    CONSTRAINT ck_chat_message_content CHECK (((recalled_at IS NOT NULL) OR (media_asset_id IS NOT NULL) OR (length(btrim(content)) > 0))),
    CONSTRAINT ck_chat_message_participants CHECK ((sender_id <> receiver_id)),
    CONSTRAINT ck_chat_message_recalled_media CHECK (((recalled_at IS NULL) OR (media_asset_id IS NULL))),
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
    type character varying(64) NOT NULL,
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
-- Name: COLUMN notification.actor_id; Type: COMMENT; Schema: message; Owner: -
--

COMMENT ON COLUMN message.notification.actor_id IS 'Optional live display reference; deleting an actor clears it without deleting the recipient notification.';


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
-- Name: notification_preference; Type: TABLE; Schema: message; Owner: -
--

CREATE TABLE message.notification_preference (
    user_id bigint NOT NULL,
    mute_replies boolean DEFAULT false NOT NULL,
    mute_mentions boolean DEFAULT false NOT NULL,
    mute_likes boolean DEFAULT false NOT NULL,
    mute_system boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: TABLE notification_preference; Type: COMMENT; Schema: message; Owner: -
--

COMMENT ON TABLE message.notification_preference IS '用户站内通知免打扰偏好。默认全部不静音；关键治理、处罚与交易订单通知始终不可静音。';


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
    CONSTRAINT ck_moderation_report_status CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'RESOLVED'::character varying, 'DISMISSED'::character varying])::text[]))),
    CONSTRAINT ck_moderation_report_target CHECK (((target_type)::text = ANY ((ARRAY['ARTICLE'::character varying, 'TOPIC'::character varying, 'REPLY'::character varying, 'COMMENT'::character varying, 'USER'::character varying])::text[])))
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
-- Name: sanction_appeal; Type: TABLE; Schema: moderation; Owner: -
--

CREATE TABLE moderation.sanction_appeal (
    id bigint NOT NULL,
    sanction_id bigint NOT NULL,
    user_id bigint NOT NULL,
    reason character varying(500) NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    reviewed_by bigint,
    review_note character varying(500) DEFAULT ''::character varying NOT NULL,
    reviewed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_sanction_appeal_review CHECK (((((status)::text = 'PENDING'::text) AND (reviewed_at IS NULL) AND (reviewed_by IS NULL)) OR (((status)::text = ANY ((ARRAY['APPROVED'::character varying, 'REJECTED'::character varying])::text[])) AND (reviewed_at IS NOT NULL)))),
    CONSTRAINT ck_sanction_appeal_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: TABLE sanction_appeal; Type: COMMENT; Schema: moderation; Owner: -
--

COMMENT ON TABLE moderation.sanction_appeal IS '用户处罚申诉记录。同一 sanction_id 仅允许一条 PENDING 申诉，审核通过时可同步解除生效中的处罚。';


--
-- Name: sanction_appeal_id_seq; Type: SEQUENCE; Schema: moderation; Owner: -
--

ALTER TABLE moderation.sanction_appeal ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME moderation.sanction_appeal_id_seq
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
-- Name: declared_interest; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.declared_interest (
    user_id bigint NOT NULL,
    tag_id bigint NOT NULL,
    declared_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: dismissed_article; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.dismissed_article (
    user_id bigint NOT NULL,
    article_id bigint NOT NULL,
    dismissed_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: home_feed_daily_stat; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.home_feed_daily_stat (
    stat_date date NOT NULL,
    reason character varying(16) NOT NULL,
    impressions bigint DEFAULT 0 NOT NULL,
    clicks bigint DEFAULT 0 NOT NULL,
    scope_type character varying(16) DEFAULT 'LEGACY'::character varying NOT NULL,
    CONSTRAINT ck_home_feed_daily_stat_counts CHECK (((impressions >= 0) AND (clicks >= 0))),
    CONSTRAINT ck_home_feed_daily_stat_reason CHECK (((reason)::text = ANY ((ARRAY['FOLLOWING'::character varying, 'INTEREST'::character varying, 'SIMILAR'::character varying, 'TITLE'::character varying, 'TRENDING'::character varying, 'FRESH'::character varying, 'DISCOVERY'::character varying])::text[]))),
    CONSTRAINT ck_home_feed_daily_stat_scope CHECK (((scope_type)::text = ANY ((ARRAY['LEGACY'::character varying, 'HOME'::character varying, 'VIDEO'::character varying, 'MUSIC'::character varying, 'GALLERY'::character varying, 'LITERATURE'::character varying, 'GAME'::character varying])::text[])))
);


--
-- Name: TABLE home_feed_daily_stat; Type: COMMENT; Schema: recommendation; Owner: -
--

COMMENT ON TABLE recommendation.home_feed_daily_stat IS '首页个性化推荐每天按推荐理由的曝光与点击（均按人去重）。stat_date 按业务时区。';


--
-- Name: COLUMN home_feed_daily_stat.scope_type; Type: COMMENT; Schema: recommendation; Owner: -
--

COMMENT ON COLUMN recommendation.home_feed_daily_stat.scope_type IS '推荐展示范围；LEGACY 为旧版按接口返回计数的数据，HOME 及各作品类型为实际可见曝光。';


--
-- Name: interest_onboarding; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.interest_onboarding (
    user_id bigint NOT NULL,
    answered_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: interest_option; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.interest_option (
    tag_id bigint NOT NULL,
    "position" integer NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_interest_option_position CHECK (("position" >= 0))
);


--
-- Name: muted_author; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.muted_author (
    user_id bigint NOT NULL,
    author_id bigint NOT NULL,
    muted_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_muted_author_not_self CHECK ((user_id <> author_id))
);


--
-- Name: muted_tag; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.muted_tag (
    user_id bigint NOT NULL,
    tag_id bigint NOT NULL,
    muted_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: privacy_setting; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.privacy_setting (
    user_id bigint NOT NULL,
    history_enabled boolean DEFAULT true NOT NULL,
    personalized_enabled boolean DEFAULT true NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: view_history; Type: TABLE; Schema: recommendation; Owner: -
--

CREATE TABLE recommendation.view_history (
    user_id bigint NOT NULL,
    article_id bigint NOT NULL,
    last_viewed_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    view_days integer DEFAULT 1 NOT NULL,
    CONSTRAINT ck_view_history_days CHECK ((view_days >= 1))
);


--
-- Name: COLUMN view_history.view_days; Type: COMMENT; Schema: recommendation; Owner: -
--

COMMENT ON COLUMN recommendation.view_history.view_days IS '在几个不同的业务日打开过：反映「回头看」，同一天刷新多次只算一次';


--
-- Name: cache_revision; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.cache_revision (
    cache_name character varying(40) NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT cache_revision_revision_check CHECK ((revision >= 0))
);


--
-- Name: TABLE cache_revision; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON TABLE system.cache_revision IS 'Transactional cache namespaces. Read from primary DB; never cache this revision in Redis.';


--
-- Name: configuration; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.configuration (
    config_key character varying(255) NOT NULL,
    config_name character varying(255),
    config_value text,
    description character varying(255),
    encrypted_secrets text DEFAULT ''::text NOT NULL,
    CONSTRAINT ck_configuration_key CHECK ((length(btrim((config_key)::text)) > 0)),
    CONSTRAINT ck_configuration_value_json CHECK (((config_value IS NULL) OR (config_value IS JSON OBJECT)))
);


--
-- Name: COLUMN configuration.encrypted_secrets; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON COLUMN system.configuration.encrypted_secrets IS 'AES-256-GCM credential envelope bound to configuration key; never returned to browsers or Redis caches.';


--
-- Name: data_import_batch; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.data_import_batch (
    id character varying(80) NOT NULL,
    source_system character varying(64) NOT NULL,
    source_sha256 character(64) NOT NULL,
    plan_sha256 character(64) NOT NULL,
    summary jsonb NOT NULL,
    applied_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT data_import_batch_plan_sha256_check CHECK ((plan_sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT data_import_batch_source_sha256_check CHECK ((source_sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT data_import_batch_summary_check CHECK ((jsonb_typeof(summary) = 'object'::text))
);


--
-- Name: TABLE data_import_batch; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON TABLE system.data_import_batch IS 'Offline maintenance receipts: file/plan hashes, counts and commit time only. No duplicate business records or source payloads.';


--
-- Name: installation_state; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.installation_state (
    id boolean DEFAULT true NOT NULL,
    initialized_at timestamp with time zone,
    initialized_by bigint,
    CONSTRAINT ck_installation_state_consistent CHECK ((((initialized_at IS NULL) AND (initialized_by IS NULL)) OR (initialized_at IS NOT NULL))),
    CONSTRAINT installation_state_id_check CHECK (id)
);


--
-- Name: TABLE installation_state; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON TABLE system.installation_state IS 'Persistent site installation marker. It remains complete when administrators are later disabled.';


--
-- Name: search_index_dirty_seq; Type: SEQUENCE; Schema: system; Owner: -
--

CREATE SEQUENCE system.search_index_dirty_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 64;


--
-- Name: search_index_dirty; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.search_index_dirty (
    scope character varying(16) NOT NULL,
    target_id bigint NOT NULL,
    revision_seq bigint DEFAULT nextval('system.search_index_dirty_seq'::regclass) NOT NULL,
    CONSTRAINT ck_search_index_dirty_scope CHECK (((scope)::text = ANY ((ARRAY['ARTICLE'::character varying, 'FORUM_TOPIC'::character varying, 'SYNONYMS'::character varying])::text[])))
);


--
-- Name: TABLE search_index_dirty; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON TABLE system.search_index_dirty IS '外部全文检索引擎增量同步脏队列：按 (scope, target_id) 自动去重并以单调递增 revision_seq 防并发覆盖';


--
-- Name: storage_location; Type: TABLE; Schema: system; Owner: -
--

CREATE TABLE system.storage_location (
    id bigint CONSTRAINT media_storage_location_id_not_null NOT NULL,
    location_code character varying(64) CONSTRAINT media_storage_location_location_code_not_null NOT NULL,
    provider_kind character varying(32) CONSTRAINT media_storage_location_provider_kind_not_null NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP CONSTRAINT media_storage_location_created_at_not_null NOT NULL,
    display_name character varying(128) DEFAULT ''::character varying NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    default_upload boolean DEFAULT false NOT NULL,
    delivery_mode character varying(32) DEFAULT 'application-stream'::character varying NOT NULL,
    delivery_base_url character varying(512) DEFAULT ''::character varying NOT NULL,
    settings_json text DEFAULT '{}'::text NOT NULL,
    encrypted_secrets text DEFAULT ''::text NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    binding_locked_at timestamp with time zone,
    CONSTRAINT ck_storage_location_code CHECK (((location_code)::text ~ '^[a-z][a-z0-9-]{1,62}$'::text)),
    CONSTRAINT ck_storage_location_delivery_mode CHECK (((delivery_mode)::text = ANY ((ARRAY['application-stream'::character varying, 'provider-presign'::character varying, 'worker-gateway'::character varying])::text[]))),
    CONSTRAINT ck_storage_location_settings_json CHECK ((settings_json IS JSON OBJECT))
);


--
-- Name: TABLE storage_location; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON TABLE system.storage_location IS '对象存储位置目录。location_code 是资产持久化标识；provider_kind 由插件工厂解释；敏感配置使用 AES-GCM 密文保存。';


--
-- Name: COLUMN storage_location.binding_locked_at; Type: COMMENT; Schema: system; Owner: -
--

COMMENT ON COLUMN system.storage_location.binding_locked_at IS 'First upload selection or existing reference. Established storage binding fields remain immutable after this timestamp.';


--
-- Name: storage_location_id_seq; Type: SEQUENCE; Schema: system; Owner: -
--

ALTER TABLE system.storage_location ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME system.storage_location_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: user_theme; Type: TABLE; Schema: theme; Owner: -
--

CREATE TABLE theme.user_theme (
    user_id bigint NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    schema_version smallint NOT NULL,
    settings jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_user_theme_schema_version CHECK ((schema_version >= 1)),
    CONSTRAINT ck_user_theme_settings CHECK (((jsonb_typeof(settings) = 'object'::text) AND (octet_length((settings)::text) <= 16384)))
);


--
-- Name: TABLE user_theme; Type: COMMENT; Schema: theme; Owner: -
--

COMMENT ON TABLE theme.user_theme IS 'Each user''s own site theme (looks and layout), shown to that user only. One row per user; settings is a versioned document.';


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
-- Name: additional_payment_receipt additional_payment_receipt_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.additional_payment_receipt
    ADD CONSTRAINT additional_payment_receipt_pkey PRIMARY KEY (payment_attempt_id, channel_trade_no);


--
-- Name: additional_recharge_receipt additional_recharge_receipt_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.additional_recharge_receipt
    ADD CONSTRAINT additional_recharge_receipt_pkey PRIMARY KEY (wallet_recharge_id, channel_trade_no);


--
-- Name: after_sale_event_evidence after_sale_event_evidence_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale_event_evidence
    ADD CONSTRAINT after_sale_event_evidence_pkey PRIMARY KEY (event_id, media_asset_id);


--
-- Name: after_sale_event after_sale_event_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale_event
    ADD CONSTRAINT after_sale_event_pkey PRIMARY KEY (id);


--
-- Name: after_sale after_sale_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale
    ADD CONSTRAINT after_sale_pkey PRIMARY KEY (id);


--
-- Name: cart_item cart_item_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.cart_item
    ADD CONSTRAINT cart_item_pkey PRIMARY KEY (id);


--
-- Name: checkout_receipt checkout_receipt_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.checkout_receipt
    ADD CONSTRAINT checkout_receipt_pkey PRIMARY KEY (buyer_id, request_key);


--
-- Name: merchant_application merchant_application_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_application
    ADD CONSTRAINT merchant_application_pkey PRIMARY KEY (id);


--
-- Name: merchant_event merchant_event_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_event
    ADD CONSTRAINT merchant_event_pkey PRIMARY KEY (id);


--
-- Name: merchant_payout_account merchant_payout_account_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_payout_account
    ADD CONSTRAINT merchant_payout_account_pkey PRIMARY KEY (merchant_id);


--
-- Name: merchant merchant_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant
    ADD CONSTRAINT merchant_pkey PRIMARY KEY (id);


--
-- Name: merchant_return_address merchant_return_address_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_return_address
    ADD CONSTRAINT merchant_return_address_pkey PRIMARY KEY (merchant_id);


--
-- Name: merchant_settlement merchant_settlement_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_settlement
    ADD CONSTRAINT merchant_settlement_pkey PRIMARY KEY (id);


--
-- Name: merchant_shipping_policy merchant_shipping_policy_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_shipping_policy
    ADD CONSTRAINT merchant_shipping_policy_pkey PRIMARY KEY (merchant_id);


--
-- Name: merchant_tier merchant_tier_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_tier
    ADD CONSTRAINT merchant_tier_pkey PRIMARY KEY (code);


--
-- Name: merchant_withdrawal merchant_withdrawal_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_withdrawal
    ADD CONSTRAINT merchant_withdrawal_pkey PRIMARY KEY (id);


--
-- Name: order_event order_event_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_event
    ADD CONSTRAINT order_event_pkey PRIMARY KEY (id);


--
-- Name: order_line_image_review order_line_image_review_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_line_image_review
    ADD CONSTRAINT order_line_image_review_pkey PRIMARY KEY (order_line_id);


--
-- Name: order_line order_line_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_line
    ADD CONSTRAINT order_line_pkey PRIMARY KEY (id);


--
-- Name: order_shipment order_shipment_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_shipment
    ADD CONSTRAINT order_shipment_pkey PRIMARY KEY (order_id);


--
-- Name: payment_attempt payment_attempt_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_attempt
    ADD CONSTRAINT payment_attempt_pkey PRIMARY KEY (id);


--
-- Name: payment_group_order payment_group_order_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_group_order
    ADD CONSTRAINT payment_group_order_pkey PRIMARY KEY (group_id, order_id);


--
-- Name: payment_group payment_group_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_group
    ADD CONSTRAINT payment_group_pkey PRIMARY KEY (id);


--
-- Name: product_storefront_metrics pk_product_storefront_metrics; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_storefront_metrics
    ADD CONSTRAINT pk_product_storefront_metrics PRIMARY KEY (product_id);


--
-- Name: product_attribute product_attribute_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_attribute
    ADD CONSTRAINT product_attribute_pkey PRIMARY KEY (id);


--
-- Name: product_category product_category_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_category
    ADD CONSTRAINT product_category_pkey PRIMARY KEY (id);


--
-- Name: product_description_image product_description_image_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_description_image
    ADD CONSTRAINT product_description_image_pkey PRIMARY KEY (product_id, asset_id);


--
-- Name: product_discount product_discount_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_discount
    ADD CONSTRAINT product_discount_pkey PRIMARY KEY (product_id);


--
-- Name: product_evaluation_image product_evaluation_image_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation_image
    ADD CONSTRAINT product_evaluation_image_pkey PRIMARY KEY (id);


--
-- Name: product_evaluation product_evaluation_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation
    ADD CONSTRAINT product_evaluation_pkey PRIMARY KEY (id);


--
-- Name: product_favorite product_favorite_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_favorite
    ADD CONSTRAINT product_favorite_pkey PRIMARY KEY (user_id, product_id);


--
-- Name: product_image product_image_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_image
    ADD CONSTRAINT product_image_pkey PRIMARY KEY (id);


--
-- Name: product_media_asset product_media_asset_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_media_asset
    ADD CONSTRAINT product_media_asset_pkey PRIMARY KEY (product_id, asset_id);


--
-- Name: product product_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product
    ADD CONSTRAINT product_pkey PRIMARY KEY (id);


--
-- Name: product_sku product_sku_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_sku
    ADD CONSTRAINT product_sku_pkey PRIMARY KEY (id);


--
-- Name: refund refund_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.refund
    ADD CONSTRAINT refund_pkey PRIMARY KEY (id);


--
-- Name: shipping_address shipping_address_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shipping_address
    ADD CONSTRAINT shipping_address_pkey PRIMARY KEY (id);


--
-- Name: shop_order shop_order_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shop_order
    ADD CONSTRAINT shop_order_pkey PRIMARY KEY (id);


--
-- Name: spend_discount spend_discount_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.spend_discount
    ADD CONSTRAINT spend_discount_pkey PRIMARY KEY (merchant_id);


--
-- Name: spend_discount_tier spend_discount_tier_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.spend_discount_tier
    ADD CONSTRAINT spend_discount_tier_pkey PRIMARY KEY (merchant_id, threshold_amount);


--
-- Name: after_sale_event_evidence uk_after_sale_event_evidence_order; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale_event_evidence
    ADD CONSTRAINT uk_after_sale_event_evidence_order UNIQUE (event_id, sort_order);


--
-- Name: cart_item uk_cart_item_user_sku; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.cart_item
    ADD CONSTRAINT uk_cart_item_user_sku UNIQUE (user_id, sku_id);


--
-- Name: merchant uk_merchant_owner; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant
    ADD CONSTRAINT uk_merchant_owner UNIQUE (owner_user_id);


--
-- Name: merchant_settlement uk_merchant_settlement_order; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_settlement
    ADD CONSTRAINT uk_merchant_settlement_order UNIQUE (order_id);


--
-- Name: merchant_withdrawal uk_merchant_withdrawal_no; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_withdrawal
    ADD CONSTRAINT uk_merchant_withdrawal_no UNIQUE (withdrawal_no);


--
-- Name: payment_attempt uk_payment_attempt_pay_no; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_attempt
    ADD CONSTRAINT uk_payment_attempt_pay_no UNIQUE (pay_no);


--
-- Name: payment_group uk_payment_group_out_trade_no; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_group
    ADD CONSTRAINT uk_payment_group_out_trade_no UNIQUE (out_trade_no);


--
-- Name: product_attribute uk_product_attribute_order; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_attribute
    ADD CONSTRAINT uk_product_attribute_order UNIQUE (product_id, sort_order);


--
-- Name: product_category uk_product_category_slug; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_category
    ADD CONSTRAINT uk_product_category_slug UNIQUE (slug);


--
-- Name: product_evaluation_image uk_product_evaluation_image_order; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation_image
    ADD CONSTRAINT uk_product_evaluation_image_order UNIQUE (evaluation_id, sort_order);


--
-- Name: product_evaluation uk_product_evaluation_order_line; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation
    ADD CONSTRAINT uk_product_evaluation_order_line UNIQUE (order_line_id);


--
-- Name: product_image uk_product_image_order; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_image
    ADD CONSTRAINT uk_product_image_order UNIQUE (product_id, sort_order);


--
-- Name: refund uk_refund_no; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.refund
    ADD CONSTRAINT uk_refund_no UNIQUE (refund_no);


--
-- Name: shop_order uk_shop_order_no; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shop_order
    ADD CONSTRAINT uk_shop_order_no UNIQUE (order_no);


--
-- Name: wallet_recharge uk_wallet_recharge_pay_no; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.wallet_recharge
    ADD CONSTRAINT uk_wallet_recharge_pay_no UNIQUE (pay_no);


--
-- Name: wallet_recharge wallet_recharge_pkey; Type: CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.wallet_recharge
    ADD CONSTRAINT wallet_recharge_pkey PRIMARY KEY (id);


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
-- Name: article_credit article_credit_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_credit
    ADD CONSTRAINT article_credit_pkey PRIMARY KEY (id);


--
-- Name: article_download article_download_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_download
    ADD CONSTRAINT article_download_pkey PRIMARY KEY (id);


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
-- Name: article_revision_media article_revision_media_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_revision_media
    ADD CONSTRAINT article_revision_media_pkey PRIMARY KEY (article_id, asset_id);


--
-- Name: article_revision article_revision_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_revision
    ADD CONSTRAINT article_revision_pkey PRIMARY KEY (article_id);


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
-- Name: article_trending_score article_trending_score_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_trending_score
    ADD CONSTRAINT article_trending_score_pkey PRIMARY KEY (article_id);


--
-- Name: article_view_dedup article_view_dedup_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_view_dedup
    ADD CONSTRAINT article_view_dedup_pkey PRIMARY KEY (article_id, viewer_key, viewed_on);


--
-- Name: contributor contributor_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.contributor
    ADD CONSTRAINT contributor_pkey PRIMARY KEY (id);


--
-- Name: document_category document_category_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_category
    ADD CONSTRAINT document_category_pkey PRIMARY KEY (id);


--
-- Name: document_category document_category_slug_key; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_category
    ADD CONSTRAINT document_category_slug_key UNIQUE (slug);


--
-- Name: document_image document_image_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_image
    ADD CONSTRAINT document_image_pkey PRIMARY KEY (document_id, asset_id);


--
-- Name: document document_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document
    ADD CONSTRAINT document_pkey PRIMARY KEY (id);


--
-- Name: document_route document_route_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_route
    ADD CONSTRAINT document_route_pkey PRIMARY KEY (path);


--
-- Name: document document_slug_key; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document
    ADD CONSTRAINT document_slug_key UNIQUE (slug);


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
-- Name: game_download_link game_download_link_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_download_link
    ADD CONSTRAINT game_download_link_pkey PRIMARY KEY (id);


--
-- Name: game_package game_package_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT game_package_pkey PRIMARY KEY (id);


--
-- Name: game_release game_release_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_release
    ADD CONSTRAINT game_release_pkey PRIMARY KEY (id);


--
-- Name: hero_pick_channel hero_pick_channel_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick_channel
    ADD CONSTRAINT hero_pick_channel_pkey PRIMARY KEY (article_type);


--
-- Name: hero_pick hero_pick_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick
    ADD CONSTRAINT hero_pick_pkey PRIMARY KEY (article_type, "position");


--
-- Name: literature_article literature_article_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_article
    ADD CONSTRAINT literature_article_pkey PRIMARY KEY (article_id);


--
-- Name: literature_chapter literature_chapter_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_chapter
    ADD CONSTRAINT literature_chapter_pkey PRIMARY KEY (id);


--
-- Name: lyrics_credit lyrics_credit_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.lyrics_credit
    ADD CONSTRAINT lyrics_credit_pkey PRIMARY KEY (id);


--
-- Name: media_asset_deletion media_asset_deletion_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset_deletion
    ADD CONSTRAINT media_asset_deletion_pkey PRIMARY KEY (asset_id);


--
-- Name: media_asset media_asset_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset
    ADD CONSTRAINT media_asset_pkey PRIMARY KEY (id);


--
-- Name: media_upload_part_lease media_upload_part_lease_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_part_lease
    ADD CONSTRAINT media_upload_part_lease_pkey PRIMARY KEY (session_id, operation_key);


--
-- Name: media_upload_session media_upload_session_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT media_upload_session_pkey PRIMARY KEY (session_id);


--
-- Name: media_upload_work media_upload_work_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_work
    ADD CONSTRAINT media_upload_work_pkey PRIMARY KEY (session_id);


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
-- Name: article_view_daily pk_article_view_daily; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_view_daily
    ADD CONSTRAINT pk_article_view_daily PRIMARY KEY (viewed_on, article_id);


--
-- Name: literature_chapter_image pk_literature_chapter_image; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_chapter_image
    ADD CONSTRAINT pk_literature_chapter_image PRIMARY KEY (chapter_id, asset_id);


--
-- Name: literature_reading_progress pk_literature_reading_progress; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_reading_progress
    ADD CONSTRAINT pk_literature_reading_progress PRIMARY KEY (user_id, article_id);


--
-- Name: media_upload_part pk_media_upload_part; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_part
    ADD CONSTRAINT pk_media_upload_part PRIMARY KEY (session_id, part_number);


--
-- Name: tag_alias pk_tag_alias; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias
    ADD CONSTRAINT pk_tag_alias PRIMARY KEY (tag_id);


--
-- Name: tag_alias_exclusion pk_tag_alias_exclusion; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias_exclusion
    ADD CONSTRAINT pk_tag_alias_exclusion PRIMARY KEY (tag_low_id, tag_high_id);


--
-- Name: site_media_reference site_media_reference_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.site_media_reference
    ADD CONSTRAINT site_media_reference_pkey PRIMARY KEY (source_kind, source_id, asset_id);


--
-- Name: subtitle_credit subtitle_credit_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.subtitle_credit
    ADD CONSTRAINT subtitle_credit_pkey PRIMARY KEY (id);


--
-- Name: tag tag_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag
    ADD CONSTRAINT tag_pkey PRIMARY KEY (id);


--
-- Name: taxonomy_term taxonomy_term_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT taxonomy_term_pkey PRIMARY KEY (id);


--
-- Name: track_credit track_credit_pkey; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.track_credit
    ADD CONSTRAINT track_credit_pkey PRIMARY KEY (id);


--
-- Name: article_asset uk_article_asset_role_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_asset
    ADD CONSTRAINT uk_article_asset_role_position UNIQUE (article_id, asset_role, "position");


--
-- Name: article_download uk_article_download_asset; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_download
    ADD CONSTRAINT uk_article_download_asset UNIQUE (article_id, asset_id);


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
-- Name: game_download_link uk_game_download_link_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_download_link
    ADD CONSTRAINT uk_game_download_link_position UNIQUE (release_id, article_id, "position");


--
-- Name: game_package uk_game_package_asset; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT uk_game_package_asset UNIQUE (article_id, asset_id);


--
-- Name: game_package uk_game_package_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT uk_game_package_position UNIQUE (release_id, article_id, "position");


--
-- Name: game_release uk_game_release_article; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_release
    ADD CONSTRAINT uk_game_release_article UNIQUE (id, article_id);


--
-- Name: game_release uk_game_release_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_release
    ADD CONSTRAINT uk_game_release_position UNIQUE (article_id, "position");


--
-- Name: hero_pick uk_hero_pick_article; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick
    ADD CONSTRAINT uk_hero_pick_article UNIQUE (article_id);


--
-- Name: literature_chapter uk_literature_chapter_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_chapter
    ADD CONSTRAINT uk_literature_chapter_position UNIQUE (article_id, "position");


--
-- Name: media_asset uk_media_asset_storage; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset
    ADD CONSTRAINT uk_media_asset_storage UNIQUE (storage_location_code, bucket_name, storage_key);


--
-- Name: media_upload_session uk_media_upload_asset; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT uk_media_upload_asset UNIQUE (asset_id);


--
-- Name: media_upload_session uk_media_upload_storage; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_session
    ADD CONSTRAINT uk_media_upload_storage UNIQUE (storage_location_code, bucket_name, storage_key);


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
-- Name: taxonomy_term uk_taxonomy_term_type_key; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT uk_taxonomy_term_type_key UNIQUE (article_type, term_key);


--
-- Name: taxonomy_term uk_taxonomy_term_type_ref; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT uk_taxonomy_term_type_ref UNIQUE (id, article_type);


--
-- Name: video_episode uk_video_episode_position; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_episode
    ADD CONSTRAINT uk_video_episode_position UNIQUE (article_id, "position");


--
-- Name: video_subtitle uk_video_subtitle_language_asset; Type: CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.video_subtitle
    ADD CONSTRAINT uk_video_subtitle_language_asset UNIQUE (episode_id, language_tag, asset_id) DEFERRABLE;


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
-- Name: catalog_item catalog_item_pkey; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.catalog_item
    ADD CONSTRAINT catalog_item_pkey PRIMARY KEY (id);


--
-- Name: equipped_item equipped_item_pkey; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.equipped_item
    ADD CONSTRAINT equipped_item_pkey PRIMARY KEY (user_id, kind);


--
-- Name: owned_item owned_item_pkey; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.owned_item
    ADD CONSTRAINT owned_item_pkey PRIMARY KEY (user_id, item_id);


--
-- Name: purchase purchase_pkey; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.purchase
    ADD CONSTRAINT purchase_pkey PRIMARY KEY (id);


--
-- Name: catalog_item uk_catalog_item_kind; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.catalog_item
    ADD CONSTRAINT uk_catalog_item_kind UNIQUE (id, kind);


--
-- Name: equipped_item uk_equipped_item_owned_item; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.equipped_item
    ADD CONSTRAINT uk_equipped_item_owned_item UNIQUE (user_id, item_id);


--
-- Name: purchase uk_purchase_idempotency; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.purchase
    ADD CONSTRAINT uk_purchase_idempotency UNIQUE (user_id, idempotency_key);


--
-- Name: purchase uk_purchase_no; Type: CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.purchase
    ADD CONSTRAINT uk_purchase_no UNIQUE (purchase_no);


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
-- Name: home_highlight home_highlight_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.home_highlight
    ADD CONSTRAINT home_highlight_pkey PRIMARY KEY ("position");


--
-- Name: hot_score_refresh hot_score_refresh_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.hot_score_refresh
    ADD CONSTRAINT hot_score_refresh_pkey PRIMARY KEY (singleton);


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
-- Name: subject_discovery_summary subject_discovery_summary_pkey; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.subject_discovery_summary
    ADD CONSTRAINT subject_discovery_summary_pkey PRIMARY KEY (visibility_tier, tag_id);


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
-- Name: home_highlight uq_forum_home_highlight_topic; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.home_highlight
    ADD CONSTRAINT uq_forum_home_highlight_topic UNIQUE (topic_id) DEFERRABLE INITIALLY DEFERRED;


--
-- Name: poll_option uq_forum_poll_option_id_poll; Type: CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_option
    ADD CONSTRAINT uq_forum_poll_option_id_poll UNIQUE (id, poll_id);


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
-- Name: api_application api_application_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.api_application
    ADD CONSTRAINT api_application_pkey PRIMARY KEY (id);


--
-- Name: api_application_redirect_uri api_application_redirect_uri_application_id_position_key; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.api_application_redirect_uri
    ADD CONSTRAINT api_application_redirect_uri_application_id_position_key UNIQUE (application_id, "position");


--
-- Name: api_application_redirect_uri api_application_redirect_uri_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.api_application_redirect_uri
    ADD CONSTRAINT api_application_redirect_uri_pkey PRIMARY KEY (application_id, redirect_uri);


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
-- Name: content_access_pass_plan content_access_pass_plan_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_plan
    ADD CONSTRAINT content_access_pass_plan_pkey PRIMARY KEY (id);


--
-- Name: content_access_pass_purchase content_access_pass_purchase_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_purchase
    ADD CONSTRAINT content_access_pass_purchase_pkey PRIMARY KEY (id);


--
-- Name: oauth_authorization_code oauth_authorization_code_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.oauth_authorization_code
    ADD CONSTRAINT oauth_authorization_code_pkey PRIMARY KEY (code_hash);


--
-- Name: oauth_user_grant oauth_user_grant_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.oauth_user_grant
    ADD CONSTRAINT oauth_user_grant_pkey PRIMARY KEY (user_id, application_id);


--
-- Name: personal_access_token personal_access_token_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.personal_access_token
    ADD CONSTRAINT personal_access_token_pkey PRIMARY KEY (id);


--
-- Name: personal_access_token personal_access_token_session_id_key; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.personal_access_token
    ADD CONSTRAINT personal_access_token_session_id_key UNIQUE (session_id);


--
-- Name: personal_access_token personal_access_token_token_hash_key; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.personal_access_token
    ADD CONSTRAINT personal_access_token_token_hash_key UNIQUE (token_hash);


--
-- Name: email_verification pk_email_verification; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.email_verification
    ADD CONSTRAINT pk_email_verification PRIMARY KEY (id);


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
-- Name: content_access_pass_purchase uk_content_access_pass_purchase_idempotency; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_purchase
    ADD CONSTRAINT uk_content_access_pass_purchase_idempotency UNIQUE (user_id, idempotency_key);


--
-- Name: content_access_pass_purchase uk_content_access_pass_purchase_no; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_purchase
    ADD CONSTRAINT uk_content_access_pass_purchase_no UNIQUE (purchase_no);


--
-- Name: email_verification uk_email_verification_target; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.email_verification
    ADD CONSTRAINT uk_email_verification_target UNIQUE NULLS NOT DISTINCT (purpose, email_normalized, user_id);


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
-- Name: auth_session uq_auth_session_id_user; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.auth_session
    ADD CONSTRAINT uq_auth_session_id_user UNIQUE (id, user_id);


--
-- Name: user_block user_block_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_block
    ADD CONSTRAINT user_block_pkey PRIMARY KEY (blocker_id, blocked_id);


--
-- Name: user_privacy_settings user_privacy_settings_pkey; Type: CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_privacy_settings
    ADD CONSTRAINT user_privacy_settings_pkey PRIMARY KEY (user_id);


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
-- Name: notification_preference notification_preference_pkey; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.notification_preference
    ADD CONSTRAINT notification_preference_pkey PRIMARY KEY (user_id);


--
-- Name: outbox_event outbox_event_pkey; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.outbox_event
    ADD CONSTRAINT outbox_event_pkey PRIMARY KEY (id);


--
-- Name: chat_conversation_summary pk_chat_conversation_summary; Type: CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_conversation_summary
    ADD CONSTRAINT pk_chat_conversation_summary PRIMARY KEY (user_id, peer_id);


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
-- Name: sanction_appeal sanction_appeal_pkey; Type: CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.sanction_appeal
    ADD CONSTRAINT sanction_appeal_pkey PRIMARY KEY (id);


--
-- Name: user_sanction user_sanction_pkey; Type: CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.user_sanction
    ADD CONSTRAINT user_sanction_pkey PRIMARY KEY (id);


--
-- Name: declared_interest pk_declared_interest; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.declared_interest
    ADD CONSTRAINT pk_declared_interest PRIMARY KEY (user_id, tag_id);


--
-- Name: dismissed_article pk_dismissed_article; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.dismissed_article
    ADD CONSTRAINT pk_dismissed_article PRIMARY KEY (user_id, article_id);


--
-- Name: home_feed_daily_stat pk_home_feed_daily_stat; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.home_feed_daily_stat
    ADD CONSTRAINT pk_home_feed_daily_stat PRIMARY KEY (stat_date, scope_type, reason);


--
-- Name: interest_onboarding pk_interest_onboarding; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.interest_onboarding
    ADD CONSTRAINT pk_interest_onboarding PRIMARY KEY (user_id);


--
-- Name: interest_option pk_interest_option; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.interest_option
    ADD CONSTRAINT pk_interest_option PRIMARY KEY (tag_id);


--
-- Name: muted_author pk_muted_author; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.muted_author
    ADD CONSTRAINT pk_muted_author PRIMARY KEY (user_id, author_id);


--
-- Name: muted_tag pk_muted_tag; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.muted_tag
    ADD CONSTRAINT pk_muted_tag PRIMARY KEY (user_id, tag_id);


--
-- Name: privacy_setting pk_privacy_setting; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.privacy_setting
    ADD CONSTRAINT pk_privacy_setting PRIMARY KEY (user_id);


--
-- Name: view_history pk_view_history; Type: CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.view_history
    ADD CONSTRAINT pk_view_history PRIMARY KEY (user_id, article_id);


--
-- Name: cache_revision cache_revision_pkey; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.cache_revision
    ADD CONSTRAINT cache_revision_pkey PRIMARY KEY (cache_name);


--
-- Name: data_import_batch data_import_batch_pkey; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.data_import_batch
    ADD CONSTRAINT data_import_batch_pkey PRIMARY KEY (id);


--
-- Name: data_import_batch data_import_batch_source_system_source_sha256_key; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.data_import_batch
    ADD CONSTRAINT data_import_batch_source_system_source_sha256_key UNIQUE (source_system, source_sha256);


--
-- Name: installation_state installation_state_pkey; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.installation_state
    ADD CONSTRAINT installation_state_pkey PRIMARY KEY (id);


--
-- Name: configuration pk_configuration; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.configuration
    ADD CONSTRAINT pk_configuration PRIMARY KEY (config_key);


--
-- Name: search_index_dirty pk_search_index_dirty; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.search_index_dirty
    ADD CONSTRAINT pk_search_index_dirty PRIMARY KEY (scope, target_id);


--
-- Name: storage_location storage_location_pkey; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.storage_location
    ADD CONSTRAINT storage_location_pkey PRIMARY KEY (id);


--
-- Name: storage_location uk_storage_location_code; Type: CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.storage_location
    ADD CONSTRAINT uk_storage_location_code UNIQUE (location_code);


--
-- Name: user_theme user_theme_pkey; Type: CONSTRAINT; Schema: theme; Owner: -
--

ALTER TABLE ONLY theme.user_theme
    ADD CONSTRAINT user_theme_pkey PRIMARY KEY (user_id);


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
-- Name: idx_after_sale_due; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_after_sale_due ON commerce.after_sale USING btree (status, due_at, id) WHERE (due_at IS NOT NULL);


--
-- Name: idx_after_sale_event_after_sale; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_after_sale_event_after_sale ON commerce.after_sale_event USING btree (after_sale_id, id);


--
-- Name: idx_after_sale_event_evidence_asset; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_after_sale_event_evidence_asset ON commerce.after_sale_event_evidence USING btree (media_asset_id, event_id);


--
-- Name: idx_after_sale_order; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_after_sale_order ON commerce.after_sale USING btree (order_id, id);


--
-- Name: idx_after_sale_status; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_after_sale_status ON commerce.after_sale USING btree (status, id);


--
-- Name: idx_cart_item_sku; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_cart_item_sku ON commerce.cart_item USING btree (sku_id, id);


--
-- Name: idx_cart_item_user; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_cart_item_user ON commerce.cart_item USING btree (user_id, id);


--
-- Name: idx_merchant_application_applicant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_application_applicant ON commerce.merchant_application USING btree (applicant_user_id, id);


--
-- Name: idx_merchant_application_merchant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_application_merchant ON commerce.merchant_application USING btree (merchant_id, id);


--
-- Name: idx_merchant_application_queue; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_application_queue ON commerce.merchant_application USING btree (status, created_at, id);


--
-- Name: idx_merchant_application_reviewer; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_application_reviewer ON commerce.merchant_application USING btree (reviewer_user_id, id);


--
-- Name: idx_merchant_display_name_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_display_name_trgm ON commerce.merchant USING gin (lower((display_name)::text) public.gin_trgm_ops);


--
-- Name: idx_merchant_event_merchant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_event_merchant ON commerce.merchant_event USING btree (merchant_id, id);


--
-- Name: idx_merchant_settlement_merchant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_settlement_merchant ON commerce.merchant_settlement USING btree (merchant_id, id);


--
-- Name: idx_merchant_status; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_status ON commerce.merchant USING btree (status, id);


--
-- Name: idx_merchant_tier; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_tier ON commerce.merchant USING btree (tier_code, id);


--
-- Name: idx_merchant_withdrawal_merchant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_withdrawal_merchant ON commerce.merchant_withdrawal USING btree (merchant_id, id);


--
-- Name: idx_merchant_withdrawal_status; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_merchant_withdrawal_status ON commerce.merchant_withdrawal USING btree (status, id);


--
-- Name: idx_order_event_order; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_event_order ON commerce.order_event USING btree (order_id, id);


--
-- Name: idx_order_line_order; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_line_order ON commerce.order_line USING btree (order_id, id);


--
-- Name: idx_order_line_product; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_line_product ON commerce.order_line USING btree (product_id, id);


--
-- Name: idx_order_line_product_title_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_line_product_title_trgm ON commerce.order_line USING gin (lower((product_title)::text) public.gin_trgm_ops);


--
-- Name: idx_order_line_sku; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_line_sku ON commerce.order_line USING btree (sku_id, id);


--
-- Name: idx_order_line_sku_name_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_line_sku_name_trgm ON commerce.order_line USING gin (lower((sku_name)::text) public.gin_trgm_ops);


--
-- Name: idx_order_shipment_pending_confirm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_order_shipment_pending_confirm ON commerce.order_shipment USING btree (shipped_at) WHERE ((confirmed_at IS NULL) AND (shipped_at IS NOT NULL));


--
-- Name: idx_payment_attempt_import_batch; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_payment_attempt_import_batch ON commerce.payment_attempt USING btree (import_batch_id) WHERE (import_batch_id IS NOT NULL);


--
-- Name: idx_payment_attempt_order; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_payment_attempt_order ON commerce.payment_attempt USING btree (order_id, id);


--
-- Name: idx_payment_attempt_status_created; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_payment_attempt_status_created ON commerce.payment_attempt USING btree (status, created_at, id);


--
-- Name: idx_payment_group_buyer_status; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_payment_group_buyer_status ON commerce.payment_group USING btree (buyer_user_id, status, id DESC);


--
-- Name: idx_payment_group_order_order; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_payment_group_order_order ON commerce.payment_group_order USING btree (order_id, group_id);


--
-- Name: idx_product_category_active; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_category_active ON commerce.product_category USING btree (is_active, "position", id);


--
-- Name: idx_product_category_listed_latest; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_category_listed_latest ON commerce.product USING btree (category_id, listed_at DESC, id DESC) WHERE ((status)::text = 'LISTED'::text);


--
-- Name: idx_product_category_parent; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_category_parent ON commerce.product_category USING btree (parent_id, "position", id);


--
-- Name: idx_product_category_ref; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_category_ref ON commerce.product USING btree (category_id, id);


--
-- Name: idx_product_description_image_asset; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_description_image_asset ON commerce.product_description_image USING btree (asset_id, product_id);


--
-- Name: idx_product_discount_active_window; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_discount_active_window ON commerce.product_discount USING btree (starts_at DESC, product_id DESC) INCLUDE (ends_at);


--
-- Name: idx_product_evaluation_admin_latest; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_admin_latest ON commerce.product_evaluation USING btree (created_at DESC, id DESC);


--
-- Name: idx_product_evaluation_author; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_author ON commerce.product_evaluation USING btree (author_user_id, id);


--
-- Name: idx_product_evaluation_content_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_content_trgm ON commerce.product_evaluation USING gin (lower((content)::text) public.gin_trgm_ops) WHERE (content IS NOT NULL);


--
-- Name: idx_product_evaluation_hidden_by; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_hidden_by ON commerce.product_evaluation USING btree (hidden_by, id);


--
-- Name: idx_product_evaluation_hidden_latest; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_hidden_latest ON commerce.product_evaluation USING btree (created_at DESC, id DESC) WHERE (hidden_at IS NOT NULL);


--
-- Name: idx_product_evaluation_product; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_product ON commerce.product_evaluation USING btree (product_id, is_system_default, created_at DESC, id DESC);


--
-- Name: idx_product_evaluation_reply_content_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_evaluation_reply_content_trgm ON commerce.product_evaluation USING gin (lower((reply_content)::text) public.gin_trgm_ops) WHERE (reply_content IS NOT NULL);


--
-- Name: idx_product_favorite_product; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_favorite_product ON commerce.product_favorite USING btree (product_id, created_at DESC);


--
-- Name: idx_product_favorite_user; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_favorite_user ON commerce.product_favorite USING btree (user_id, created_at DESC);


--
-- Name: idx_product_listed_latest; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_listed_latest ON commerce.product USING btree (listed_at DESC, id DESC) WHERE ((status)::text = 'LISTED'::text);


--
-- Name: idx_product_media_asset_asset; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_media_asset_asset ON commerce.product_media_asset USING btree (asset_id, product_id);


--
-- Name: idx_product_merchant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_merchant ON commerce.product USING btree (merchant_id, status, id);


--
-- Name: idx_product_merchant_listed_latest; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_merchant_listed_latest ON commerce.product USING btree (merchant_id, listed_at DESC, id DESC) WHERE ((status)::text = 'LISTED'::text);


--
-- Name: idx_product_review_queue; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_review_queue ON commerce.product USING btree (status, created_at, id);


--
-- Name: idx_product_reviewer; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_reviewer ON commerce.product USING btree (reviewer_user_id, id);


--
-- Name: idx_product_sku_product; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_sku_product ON commerce.product_sku USING btree (product_id, "position", id);


--
-- Name: idx_product_storefront; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront ON commerce.product USING btree (status, category_id, id);


--
-- Name: idx_product_storefront_metrics_min_cash_price_asc; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront_metrics_min_cash_price_asc ON commerce.product_storefront_metrics USING btree (min_cash_price, product_id);


--
-- Name: idx_product_storefront_metrics_min_cash_price_desc; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront_metrics_min_cash_price_desc ON commerce.product_storefront_metrics USING btree (min_cash_price DESC NULLS LAST, product_id);


--
-- Name: idx_product_storefront_metrics_min_points_price_asc; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront_metrics_min_points_price_asc ON commerce.product_storefront_metrics USING btree (min_points_price, product_id);


--
-- Name: idx_product_storefront_metrics_min_points_price_desc; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront_metrics_min_points_price_desc ON commerce.product_storefront_metrics USING btree (min_points_price DESC NULLS LAST, product_id);


--
-- Name: idx_product_storefront_metrics_rating; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront_metrics_rating ON commerce.product_storefront_metrics USING btree (avg_score DESC NULLS LAST, visible_review_count DESC, product_id DESC);


--
-- Name: idx_product_storefront_metrics_sales; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_storefront_metrics_sales ON commerce.product_storefront_metrics USING btree (sold_qty DESC, favorite_count DESC, product_id DESC);


--
-- Name: idx_product_subtitle_lower_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_subtitle_lower_trgm ON commerce.product USING gin (lower((subtitle)::text) public.gin_trgm_ops);


--
-- Name: idx_product_title_lower_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_product_title_lower_trgm ON commerce.product USING gin (lower((title)::text) public.gin_trgm_ops);


--
-- Name: idx_refund_after_sale; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_refund_after_sale ON commerce.refund USING btree (after_sale_id, id) WHERE (after_sale_id IS NOT NULL);


--
-- Name: idx_refund_order; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_refund_order ON commerce.refund USING btree (order_id, id);


--
-- Name: idx_refund_payment_attempt; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_refund_payment_attempt ON commerce.refund USING btree (payment_attempt_id) WHERE (payment_attempt_id IS NOT NULL);


--
-- Name: idx_refund_status; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_refund_status ON commerce.refund USING btree (status, id);


--
-- Name: idx_shipping_address_user; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shipping_address_user ON commerce.shipping_address USING btree (user_id, id DESC);


--
-- Name: idx_shop_order_buyer; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_buyer ON commerce.shop_order USING btree (buyer_user_id, id DESC);


--
-- Name: idx_shop_order_buyer_created; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_buyer_created ON commerce.shop_order USING btree (buyer_user_id, created_at DESC, id DESC);


--
-- Name: idx_shop_order_buyer_status_created; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_buyer_status_created ON commerce.shop_order USING btree (buyer_user_id, status, created_at DESC, id DESC);


--
-- Name: idx_shop_order_import_batch; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_import_batch ON commerce.shop_order USING btree (import_batch_id) WHERE (import_batch_id IS NOT NULL);


--
-- Name: idx_shop_order_merchant; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_merchant ON commerce.shop_order USING btree (merchant_id, status, id);


--
-- Name: idx_shop_order_merchant_latest; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_merchant_latest ON commerce.shop_order USING btree (merchant_id, id DESC);


--
-- Name: idx_shop_order_order_no_trgm; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_order_no_trgm ON commerce.shop_order USING gin (lower((order_no)::text) public.gin_trgm_ops);


--
-- Name: idx_shop_order_pending_timeout; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_pending_timeout ON commerce.shop_order USING btree (status, created_at, id);


--
-- Name: idx_shop_order_shipped; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_shipped ON commerce.shop_order USING btree (id) WHERE ((status)::text = 'SHIPPED'::text);


--
-- Name: idx_shop_order_unsettled; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_shop_order_unsettled ON commerce.shop_order USING btree (id) WHERE (((status)::text = 'FULFILLED'::text) AND (settled_at IS NULL) AND ((settlement_mode)::text = 'AUTOMATIC'::text));


--
-- Name: idx_wallet_recharge_import_batch; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_wallet_recharge_import_batch ON commerce.wallet_recharge USING btree (import_batch_id) WHERE (import_batch_id IS NOT NULL);


--
-- Name: idx_wallet_recharge_status_created; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_wallet_recharge_status_created ON commerce.wallet_recharge USING btree (status, created_at, id);


--
-- Name: idx_wallet_recharge_user; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_wallet_recharge_user ON commerce.wallet_recharge USING btree (user_id, id DESC);


--
-- Name: idx_wallet_recharge_user_created; Type: INDEX; Schema: commerce; Owner: -
--

CREATE INDEX idx_wallet_recharge_user_created ON commerce.wallet_recharge USING btree (user_id, created_at DESC, id DESC);


--
-- Name: uk_after_sale_order_open; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_after_sale_order_open ON commerce.after_sale USING btree (order_id) WHERE (((status)::text <> 'REFUNDED'::text) AND ((status)::text <> 'WITHDRAWN'::text) AND ((status)::text <> 'CLOSED'::text));


--
-- Name: uk_merchant_application_pending; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_merchant_application_pending ON commerce.merchant_application USING btree (applicant_user_id) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: uk_merchant_withdrawal_pending; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_merchant_withdrawal_pending ON commerce.merchant_withdrawal USING btree (merchant_id) WHERE (((status)::text = 'REQUESTED'::text) OR ((status)::text = 'PROCESSING'::text));


--
-- Name: uk_payment_attempt_order_paid; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_payment_attempt_order_paid ON commerce.payment_attempt USING btree (order_id) WHERE ((status)::text = 'PAID'::text);


--
-- Name: uk_product_sku_code; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_product_sku_code ON commerce.product_sku USING btree (product_id, sku_code) WHERE (sku_code IS NOT NULL);


--
-- Name: uk_refund_attempt_live; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_refund_attempt_live ON commerce.refund USING btree (payment_attempt_id) WHERE ((payment_attempt_id IS NOT NULL) AND ((status)::text <> 'FAILED'::text));


--
-- Name: uk_refund_order_wallet_live; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_refund_order_wallet_live ON commerce.refund USING btree (order_id) WHERE ((payment_attempt_id IS NULL) AND ((status)::text <> 'FAILED'::text));


--
-- Name: uk_shipping_address_default; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_shipping_address_default ON commerce.shipping_address USING btree (user_id) WHERE is_default;


--
-- Name: uk_shop_order_idempotency; Type: INDEX; Schema: commerce; Owner: -
--

CREATE UNIQUE INDEX uk_shop_order_idempotency ON commerce.shop_order USING btree (buyer_user_id, idempotency_key, merchant_id) WHERE (idempotency_key IS NOT NULL);


--
-- Name: idx_article_active_summary_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_active_summary_trgm ON content.article USING gin (summary public.gin_trgm_ops) WHERE ((deleted_at IS NULL) AND (summary IS NOT NULL));


--
-- Name: idx_article_active_title_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_active_title_trgm ON content.article USING gin (title public.gin_trgm_ops) WHERE (deleted_at IS NULL);


--
-- Name: idx_article_admin_type_latest; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_admin_type_latest ON content.article USING btree (article_type, created_at DESC, id DESC) WHERE (deleted_at IS NULL);


--
-- Name: idx_article_asset_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_asset_asset ON content.article_asset USING btree (asset_id);


--
-- Name: idx_article_author_latest; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_author_latest ON content.article USING btree (author_id, created_at DESC, id DESC);


--
-- Name: idx_article_author_public_published; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_author_public_published ON content.article USING btree (author_id, published_at DESC, id DESC) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_author_status_updated; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_author_status_updated ON content.article USING btree (author_id, status, updated_at DESC, id DESC) WHERE (deleted_at IS NULL);


--
-- Name: idx_article_author_updated; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_author_updated ON content.article USING btree (author_id, updated_at DESC, id DESC) WHERE (deleted_at IS NULL);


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

CREATE INDEX idx_article_cover_asset ON content.article USING btree (cover_asset_id, deleted_at) WHERE (cover_asset_id IS NOT NULL);


--
-- Name: idx_article_credit_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_credit_article ON content.article_credit USING btree (article_id, "position", id);


--
-- Name: idx_article_credit_contributor; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_credit_contributor ON content.article_credit USING btree (contributor_id, article_id) WHERE (contributor_id IS NOT NULL);


--
-- Name: idx_article_credit_credited_name_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_credit_credited_name_trgm ON content.article_credit USING gin (credited_name public.gin_trgm_ops);


--
-- Name: idx_article_download_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_download_asset ON content.article_download USING btree (asset_id, article_id);


--
-- Name: idx_article_in_review_updated; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_in_review_updated ON content.article USING btree (updated_at, id) WHERE (((status)::text = 'IN_REVIEW'::text) AND (deleted_at IS NULL));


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
-- Name: idx_article_public_id; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_public_id ON content.article USING btree (id) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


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
-- Name: idx_article_revision_media_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_revision_media_asset ON content.article_revision_media USING btree (asset_id);


--
-- Name: idx_article_revision_review_queue; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_revision_review_queue ON content.article_revision USING btree (submitted_at, article_id) WHERE ((status)::text = 'IN_REVIEW'::text);


--
-- Name: idx_article_search_text_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_search_text_trgm ON content.article USING gin (search_text public.gin_trgm_ops) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_search_vector; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_search_vector ON content.article USING gin (search_vector) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_tag_tag_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_tag_tag_article ON content.article_tag USING btree (tag_id, article_id);


--
-- Name: idx_article_taxonomy_article_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_article_order ON content.article_taxonomy USING btree (article_id, "position", term_id);


--
-- Name: idx_article_taxonomy_article_type; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_article_type ON content.article_taxonomy USING btree (article_id, article_type);


--
-- Name: idx_article_taxonomy_term_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_term_article ON content.article_taxonomy USING btree (term_id, article_id);


--
-- Name: idx_article_taxonomy_term_type; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_taxonomy_term_type ON content.article_taxonomy USING btree (term_id, article_type);


--
-- Name: idx_article_title_similarity; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_title_similarity ON content.article USING gist (content.bare_title((title)::text) public.gist_trgm_ops) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_title_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_title_trgm ON content.article USING gin (title public.gin_trgm_ops) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_trending_score_has_recent; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_trending_score_has_recent ON content.article_trending_score USING btree (article_id) WHERE (has_recent_views = true);


--
-- Name: idx_article_trending_score_historical; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_trending_score_historical ON content.article_trending_score USING btree (historical_trending_score DESC, article_id DESC);


--
-- Name: idx_article_trending_score_recent; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_trending_score_recent ON content.article_trending_score USING btree (recent_trending_score DESC, article_id DESC);


--
-- Name: idx_article_type_in_review_updated; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_type_in_review_updated ON content.article USING btree (article_type, updated_at, id) WHERE (((status)::text = 'IN_REVIEW'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_type_public_id; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_type_public_id ON content.article USING btree (article_type, id) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_type_public_latest; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_type_public_latest ON content.article USING btree (article_type, published_at DESC, id DESC) WHERE (((status)::text = 'PUBLISHED'::text) AND ((visibility)::text = 'PUBLIC'::text) AND (deleted_at IS NULL));


--
-- Name: idx_article_view_daily_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_article_view_daily_article ON content.article_view_daily USING btree (article_id, viewed_on);


--
-- Name: idx_content_article_view_dedup_day; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_content_article_view_dedup_day ON content.article_view_dedup USING btree (viewed_on);


--
-- Name: idx_content_tag_name_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_content_tag_name_trgm ON content.tag USING gin (name public.gin_trgm_ops);


--
-- Name: idx_content_tag_usage_id; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_content_tag_usage_id ON content.tag USING btree (usage_count DESC, id);


--
-- Name: idx_contributor_name; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_contributor_name ON content.contributor USING btree (normalized_name);


--
-- Name: idx_document_catalog; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_catalog ON content.document USING btree (category_id, "position", id);


--
-- Name: idx_document_created_by; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_created_by ON content.document USING btree (created_by);


--
-- Name: idx_document_image_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_image_asset ON content.document_image USING btree (asset_id);


--
-- Name: idx_document_public_catalog; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_public_catalog ON content.document USING btree (category_id, "position", id) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_document_route_document; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_route_document ON content.document_route USING btree (document_id);


--
-- Name: idx_document_search; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_search ON content.document USING gin (search_text public.gin_trgm_ops) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_document_updated_by; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_document_updated_by ON content.document USING btree (updated_by);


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
-- Name: idx_game_article_developer_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_game_article_developer_trgm ON content.game_article USING gin (developer public.gin_trgm_ops) WHERE (developer IS NOT NULL);


--
-- Name: idx_game_article_engine_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_game_article_engine_trgm ON content.game_article USING gin (engine public.gin_trgm_ops) WHERE (engine IS NOT NULL);


--
-- Name: idx_game_download_link_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_game_download_link_article ON content.game_download_link USING btree (article_id);


--
-- Name: idx_game_package_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_game_package_asset ON content.game_package USING btree (asset_id);


--
-- Name: idx_hero_pick_channel_editor; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_hero_pick_channel_editor ON content.hero_pick_channel USING btree (updated_by) WHERE (updated_by IS NOT NULL);


--
-- Name: idx_hero_pick_editor; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_hero_pick_editor ON content.hero_pick USING btree (updated_by) WHERE (updated_by IS NOT NULL);


--
-- Name: idx_literature_chapter_image_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_literature_chapter_image_asset ON content.literature_chapter_image USING btree (asset_id);


--
-- Name: idx_literature_chapter_search_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_literature_chapter_search_trgm ON content.literature_chapter USING gin (search_text public.gin_trgm_ops);


--
-- Name: idx_literature_reading_progress_article; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_literature_reading_progress_article ON content.literature_reading_progress USING btree (article_id);


--
-- Name: idx_literature_reading_progress_chapter; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_literature_reading_progress_chapter ON content.literature_reading_progress USING btree (chapter_id);


--
-- Name: idx_literature_reading_progress_user_updated; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_literature_reading_progress_user_updated ON content.literature_reading_progress USING btree (user_id, updated_at DESC);


--
-- Name: idx_lyrics_credit_contributor; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_lyrics_credit_contributor ON content.lyrics_credit USING btree (contributor_id, lyrics_id) WHERE (contributor_id IS NOT NULL);


--
-- Name: idx_lyrics_credit_lyrics; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_lyrics_credit_lyrics ON content.lyrics_credit USING btree (lyrics_id, "position", id);


--
-- Name: idx_media_asset_deletion_pending; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_asset_deletion_pending ON content.media_asset_deletion USING btree (next_attempt_at, asset_id) WHERE (completed_at IS NULL);


--
-- Name: idx_media_asset_original_filename_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_asset_original_filename_trgm ON content.media_asset USING gin (original_filename public.gin_trgm_ops) WHERE (original_filename IS NOT NULL);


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
-- Name: idx_media_asset_storage_location; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_asset_storage_location ON content.media_asset USING btree (storage_location_code);


--
-- Name: idx_media_part_lease_expiry; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_part_lease_expiry ON content.media_upload_part_lease USING btree (lease_until);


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
-- Name: idx_media_upload_session_owner_asset_non_work; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_session_owner_asset_non_work ON content.media_upload_session USING btree (owner_id, asset_id) WHERE ((asset_id IS NOT NULL) AND ((purpose)::text <> 'WORK'::text));


--
-- Name: idx_media_upload_session_storage_location; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_session_storage_location ON content.media_upload_session USING btree (storage_location_code);


--
-- Name: idx_media_upload_work_ready; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_media_upload_work_ready ON content.media_upload_work USING btree (available_at, session_id);


--
-- Name: idx_music_article_album_artist_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_article_album_artist_trgm ON content.music_article USING gin (album_artist public.gin_trgm_ops) WHERE (album_artist IS NOT NULL);


--
-- Name: idx_music_article_album_title_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_article_album_title_trgm ON content.music_article USING gin (album_title public.gin_trgm_ops) WHERE (album_title IS NOT NULL);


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
-- Name: idx_music_track_artist_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_artist_trgm ON content.music_track USING gin (artist public.gin_trgm_ops) WHERE (artist IS NOT NULL);


--
-- Name: idx_music_track_audio_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_audio_asset ON content.music_track USING btree (audio_asset_id);


--
-- Name: idx_music_track_cover_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_cover_asset ON content.music_track USING btree (cover_asset_id) WHERE (cover_asset_id IS NOT NULL);


--
-- Name: idx_music_track_title_trgm; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_music_track_title_trgm ON content.music_track USING gin (title public.gin_trgm_ops);


--
-- Name: idx_site_media_reference_asset; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_site_media_reference_asset ON content.site_media_reference USING btree (asset_id);


--
-- Name: idx_subtitle_credit_contributor; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_subtitle_credit_contributor ON content.subtitle_credit USING btree (contributor_id, subtitle_id) WHERE (contributor_id IS NOT NULL);


--
-- Name: idx_subtitle_credit_subtitle; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_subtitle_credit_subtitle ON content.subtitle_credit USING btree (subtitle_id, "position", id);


--
-- Name: idx_tag_alias_canonical; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_tag_alias_canonical ON content.tag_alias USING btree (canonical_tag_id);


--
-- Name: idx_tag_alias_created_by; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_tag_alias_created_by ON content.tag_alias USING btree (created_by) WHERE (created_by IS NOT NULL);


--
-- Name: idx_tag_alias_exclusion_created_by; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_tag_alias_exclusion_created_by ON content.tag_alias_exclusion USING btree (created_by) WHERE (created_by IS NOT NULL);


--
-- Name: idx_tag_alias_exclusion_high; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_tag_alias_exclusion_high ON content.tag_alias_exclusion USING btree (tag_high_id);


--
-- Name: idx_taxonomy_term_parent_type; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_taxonomy_term_parent_type ON content.taxonomy_term USING btree (parent_id, article_type) WHERE (parent_id IS NOT NULL);


--
-- Name: idx_taxonomy_term_type_order; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_taxonomy_term_type_order ON content.taxonomy_term USING btree (article_type, active, "position", id);


--
-- Name: idx_track_credit_contributor; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_track_credit_contributor ON content.track_credit USING btree (contributor_id, track_id) WHERE (contributor_id IS NOT NULL);


--
-- Name: idx_track_credit_track; Type: INDEX; Schema: content; Owner: -
--

CREATE INDEX idx_track_credit_track ON content.track_credit USING btree (track_id, "position", id);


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
-- Name: uk_article_credit_source; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_article_credit_source ON content.article_credit USING btree (article_id, source_field) WHERE ((source_field)::text <> 'MANUAL'::text);


--
-- Name: uk_game_release_unnamed; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_game_release_unnamed ON content.game_release USING btree (article_id) WHERE (version_name IS NULL);


--
-- Name: uk_game_release_version; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_game_release_version ON content.game_release USING btree (article_id, lower((version_name)::text)) WHERE (version_name IS NOT NULL);


--
-- Name: uk_media_asset_location_object; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_media_asset_location_object ON content.media_asset USING btree (storage_location_code, provider_object_id) WHERE (provider_object_id IS NOT NULL);


--
-- Name: uk_media_upload_idempotency; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_media_upload_idempotency ON content.media_upload_session USING btree (owner_id, idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: uk_music_lyrics_default_language; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_music_lyrics_default_language ON content.music_lyrics USING btree (track_id, language_tag) WHERE is_default;


--
-- Name: uk_track_credit_source; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_track_credit_source ON content.track_credit USING btree (track_id, source_field) WHERE ((source_field)::text <> 'MANUAL'::text);


--
-- Name: uk_video_subtitle_default_language; Type: INDEX; Schema: content; Owner: -
--

CREATE UNIQUE INDEX uk_video_subtitle_default_language ON content.video_subtitle USING btree (episode_id, language_tag) WHERE is_default;


--
-- Name: idx_catalog_item_listed; Type: INDEX; Schema: decoration; Owner: -
--

CREATE INDEX idx_catalog_item_listed ON decoration.catalog_item USING btree (kind, sort_order, id) WHERE listed;


--
-- Name: idx_equipped_item_catalog_item; Type: INDEX; Schema: decoration; Owner: -
--

CREATE INDEX idx_equipped_item_catalog_item ON decoration.equipped_item USING btree (item_id, kind);


--
-- Name: idx_owned_item_item; Type: INDEX; Schema: decoration; Owner: -
--

CREATE INDEX idx_owned_item_item ON decoration.owned_item USING btree (item_id);


--
-- Name: idx_purchase_item; Type: INDEX; Schema: decoration; Owner: -
--

CREATE INDEX idx_purchase_item ON decoration.purchase USING btree (item_id);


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
-- Name: idx_forum_board_last_topic; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_board_last_topic ON forum.board USING btree (last_topic_id) WHERE (last_topic_id IS NOT NULL);


--
-- Name: idx_forum_home_highlight_editor; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_home_highlight_editor ON forum.home_highlight USING btree (updated_by);


--
-- Name: idx_forum_moderation_target; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_moderation_target ON forum.moderation_event USING btree (target_type, target_id, id DESC);


--
-- Name: idx_forum_moderator_application_board; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_moderator_application_board ON forum.moderator_application USING btree (board_id);


--
-- Name: idx_forum_moderator_application_status; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_moderator_application_status ON forum.moderator_application USING btree (status, created_at);


--
-- Name: idx_forum_moderator_application_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_moderator_application_user ON forum.moderator_application USING btree (user_id);


--
-- Name: idx_forum_poll_option_poll; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_poll_option_poll ON forum.poll_option USING btree (poll_id, sort, id);


--
-- Name: idx_forum_poll_vote_option; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_poll_vote_option ON forum.poll_vote USING btree (option_id, poll_id);


--
-- Name: idx_forum_poll_vote_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_poll_vote_user ON forum.poll_vote USING btree (user_id);


--
-- Name: idx_forum_reply_admin_status_latest; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_admin_status_latest ON forum.reply USING btree (status, created_at DESC, id DESC);


--
-- Name: idx_forum_reply_author; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_author ON forum.reply USING btree (author_id);


--
-- Name: idx_forum_reply_content_html_trgm; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_content_html_trgm ON forum.reply USING gin (content_html public.gin_trgm_ops);


--
-- Name: idx_forum_reply_highlighted; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_highlighted ON forum.reply USING btree (topic_id, id) WHERE (highlighted AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_reply_latest; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_latest ON forum.reply USING btree (topic_id, created_at DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_reply_parent; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_parent ON forum.reply USING btree (parent_reply_id) WHERE (parent_reply_id IS NOT NULL);


--
-- Name: idx_forum_reply_parent_published; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_parent_published ON forum.reply USING btree (parent_reply_id, id) INCLUDE (author_id) WHERE ((parent_reply_id IS NOT NULL) AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_reply_reaction_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_reaction_user ON forum.reply_reaction USING btree (user_id);


--
-- Name: idx_forum_reply_to_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_to_user ON forum.reply USING btree (reply_to_user_id) WHERE (reply_to_user_id IS NOT NULL);


--
-- Name: idx_forum_reply_topic; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_topic ON forum.reply USING btree (topic_id, id);


--
-- Name: idx_forum_reply_topic_author_published; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_topic_author_published ON forum.reply USING btree (topic_id, author_id) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_reply_topic_hot; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_topic_hot ON forum.reply USING btree (topic_id, reaction_count DESC, id DESC) WHERE ((parent_reply_id IS NULL) AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_reply_topic_root_id; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_reply_topic_root_id ON forum.reply USING btree (topic_id, id) WHERE ((parent_reply_id IS NULL) AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_subject_discovery_summary_rank; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_subject_discovery_summary_rank ON forum.subject_discovery_summary USING btree (visibility_tier, hot_score_sum DESC, post_count DESC, last_reply_at DESC NULLS LAST, tag_id DESC);


--
-- Name: idx_forum_subject_discovery_summary_tag; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_subject_discovery_summary_tag ON forum.subject_discovery_summary USING btree (tag_id);


--
-- Name: idx_forum_tag_admin_list; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_tag_admin_list ON forum.tag USING btree (kind, pinned DESC, usage_count DESC, id DESC);


--
-- Name: idx_forum_tag_name_trgm; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_tag_name_trgm ON forum.tag USING gin (name public.gin_trgm_ops);


--
-- Name: idx_forum_topic_accepted_reply; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_accepted_reply ON forum.topic USING btree (accepted_reply_id) WHERE (accepted_reply_id IS NOT NULL);


--
-- Name: idx_forum_topic_admin_latest; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_admin_latest ON forum.topic USING btree (created_at DESC, id DESC) WHERE ((status)::text <> 'DRAFT'::text);


--
-- Name: idx_forum_topic_admin_status_latest; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_admin_status_latest ON forum.topic USING btree (status, created_at DESC, id DESC);


--
-- Name: idx_forum_topic_author; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_author ON forum.topic USING btree (author_id, created_at DESC, id DESC);


--
-- Name: idx_forum_topic_author_published; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_author_published ON forum.topic USING btree (author_id, published_at DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_board; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_board ON forum.topic USING btree (board_id);


--
-- Name: idx_forum_topic_board_hot; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_board_hot ON forum.topic USING btree (board_id, hot_score DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_board_newest; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_board_newest ON forum.topic USING btree (board_id, created_at DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_forum_topic_board_score; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_board_score ON forum.topic USING btree (board_id, score_total DESC, id DESC) WHERE ((status)::text = 'PUBLISHED'::text);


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
-- Name: idx_forum_topic_last_reply_user; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_last_reply_user ON forum.topic USING btree (last_reply_user_id) WHERE (last_reply_user_id IS NOT NULL);


--
-- Name: idx_forum_topic_non_draft_title_trgm; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_non_draft_title_trgm ON forum.topic USING gin (title public.gin_trgm_ops) WHERE ((status)::text <> 'DRAFT'::text);


--
-- Name: idx_forum_topic_pinned; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_pinned ON forum.topic USING btree (board_id) WHERE (((pinned_scope)::text <> 'NONE'::text) AND ((status)::text = 'PUBLISHED'::text));


--
-- Name: idx_forum_topic_published_restricted; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_forum_topic_published_restricted ON forum.topic USING btree (id) WHERE (((status)::text = 'PUBLISHED'::text) AND ((view_access)::text <> 'PUBLIC'::text));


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
-- Name: idx_topic_search_text_trgm; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_topic_search_text_trgm ON forum.topic USING gin (search_text public.gin_trgm_ops) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_topic_static_score; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_topic_static_score ON forum.topic USING btree ((((((view_count)::numeric + ((favorite_count)::numeric * (10)::numeric)) + ((reply_count)::numeric * (5)::numeric)) + ((score_total)::numeric * (10)::numeric))) DESC) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_topic_title_trgm; Type: INDEX; Schema: forum; Owner: -
--

CREATE INDEX idx_topic_title_trgm ON forum.topic USING gin (title public.gin_trgm_ops) WHERE ((status)::text = 'PUBLISHED'::text);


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
-- Name: idx_api_application_owner; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_api_application_owner ON identity.api_application USING btree (owner_id, created_at, id);


--
-- Name: idx_auth_session_application; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_application ON identity.auth_session USING btree (application_id) WHERE (application_id IS NOT NULL);


--
-- Name: idx_auth_session_expired; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_expired ON identity.auth_session USING btree (expires_at) WHERE (revoked_at IS NULL);


--
-- Name: idx_auth_session_replaced_by; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_replaced_by ON identity.auth_session USING btree (replaced_by_id);


--
-- Name: idx_auth_session_user_application; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_user_application ON identity.auth_session USING btree (user_id, application_id) WHERE ((application_id IS NOT NULL) AND (revoked_at IS NULL));


--
-- Name: idx_auth_session_user_family; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_auth_session_user_family ON identity.auth_session USING btree (user_id, revoked_at, family_id);


--
-- Name: idx_content_access_pass_granted_by; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_granted_by ON identity.content_access_pass USING btree (granted_by);


--
-- Name: idx_content_access_pass_purchase_plan; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_purchase_plan ON identity.content_access_pass_purchase USING btree (plan_id);


--
-- Name: idx_content_access_pass_revoked_by; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_revoked_by ON identity.content_access_pass USING btree (revoked_by);


--
-- Name: idx_content_access_pass_user; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_access_pass_user ON identity.content_access_pass USING btree (user_id);


--
-- Name: idx_content_pass_purchase_import_batch; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_pass_purchase_import_batch ON identity.content_access_pass_purchase USING btree (import_batch_id) WHERE (import_batch_id IS NOT NULL);


--
-- Name: idx_content_pass_purchase_no_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_pass_purchase_no_trgm ON identity.content_access_pass_purchase USING gin (lower((purchase_no)::text) public.gin_trgm_ops);


--
-- Name: idx_content_pass_purchase_plan_name_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_pass_purchase_plan_name_trgm ON identity.content_access_pass_purchase USING gin (lower((plan_name)::text) public.gin_trgm_ops);


--
-- Name: idx_content_pass_purchase_user_created; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_content_pass_purchase_user_created ON identity.content_access_pass_purchase USING btree (user_id, created_at DESC, id DESC);


--
-- Name: idx_email_verification_expires; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_email_verification_expires ON identity.email_verification USING btree (expires_at);


--
-- Name: idx_email_verification_user; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_email_verification_user ON identity.email_verification USING btree (user_id) WHERE (user_id IS NOT NULL);


--
-- Name: idx_external_account_user; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_external_account_user ON identity.external_account USING btree (user_id);


--
-- Name: idx_oauth_authorization_code_application; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_oauth_authorization_code_application ON identity.oauth_authorization_code USING btree (application_id);


--
-- Name: idx_oauth_authorization_code_expiry; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_oauth_authorization_code_expiry ON identity.oauth_authorization_code USING btree (expires_at);


--
-- Name: idx_oauth_authorization_code_user_app; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_oauth_authorization_code_user_app ON identity.oauth_authorization_code USING btree (user_id, application_id);


--
-- Name: idx_oauth_user_grant_application; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_oauth_user_grant_application ON identity.oauth_user_grant USING btree (application_id);


--
-- Name: idx_personal_access_token_expiry; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_personal_access_token_expiry ON identity.personal_access_token USING btree (expires_at, id);


--
-- Name: idx_personal_access_token_user; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_personal_access_token_user ON identity.personal_access_token USING btree (user_id, created_at DESC, id DESC);


--
-- Name: idx_user_account_active_id; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_active_id ON identity.user_account USING btree (id DESC) WHERE (status = 1);


--
-- Name: idx_user_account_banned; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_banned ON identity.user_account USING btree (id) WHERE (status <> ALL (ARRAY[1, 2]));


--
-- Name: idx_user_account_email_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_email_trgm ON identity.user_account USING gin (email_normalized public.gin_trgm_ops);


--
-- Name: idx_user_account_nickname_lower_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_nickname_lower_trgm ON identity.user_account USING gin (lower((COALESCE(nickname, ''::character varying))::text) public.gin_trgm_ops);


--
-- Name: idx_user_account_system; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_system ON identity.user_account USING btree (id) WHERE (status = 2);


--
-- Name: idx_user_account_username_trgm; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_account_username_trgm ON identity.user_account USING gin (username_normalized public.gin_trgm_ops);


--
-- Name: idx_user_block_blocked; Type: INDEX; Schema: identity; Owner: -
--

CREATE INDEX idx_user_block_blocked ON identity.user_block USING btree (blocked_id);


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
-- Name: uk_content_access_pass_plan_listed_tier_duration; Type: INDEX; Schema: identity; Owner: -
--

CREATE UNIQUE INDEX uk_content_access_pass_plan_listed_tier_duration ON identity.content_access_pass_plan USING btree (max_rating, COALESCE(duration_days, 0)) WHERE listed;


--
-- Name: uq_auth_session_selector; Type: INDEX; Schema: identity; Owner: -
--

CREATE UNIQUE INDEX uq_auth_session_selector ON identity.auth_session USING btree (refresh_selector);


--
-- Name: idx_article_reaction_article_like_recent; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_article_reaction_article_like_recent ON interaction.article_reaction USING btree (article_id, created_at DESC, user_id DESC) WHERE ((reaction_type)::text = 'LIKE'::text);


--
-- Name: idx_article_reaction_user_created; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_article_reaction_user_created ON interaction.article_reaction USING btree (user_id, created_at DESC, id DESC);


--
-- Name: idx_comment_admin_status_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_admin_status_latest ON interaction.comment USING btree (status, created_at DESC, id DESC);


--
-- Name: idx_comment_article_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_article_latest ON interaction.comment USING btree (article_id, status, created_at DESC, id DESC);


--
-- Name: idx_comment_article_user_visible; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_article_user_visible ON interaction.comment USING btree (article_id, user_id) WHERE ((status)::text = 'VISIBLE'::text);


--
-- Name: idx_comment_content_text_trgm; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_content_text_trgm ON interaction.comment USING gin (content_text public.gin_trgm_ops);


--
-- Name: idx_comment_deleted_by; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_deleted_by ON interaction.comment USING btree (deleted_by) WHERE (deleted_by IS NOT NULL);


--
-- Name: idx_comment_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_latest ON interaction.comment USING btree (created_at DESC, id DESC);


--
-- Name: idx_comment_parent_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_parent_latest ON interaction.comment USING btree (parent_id, created_at, id) WHERE (parent_id IS NOT NULL);


--
-- Name: idx_comment_pending_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_pending_latest ON interaction.comment USING btree (created_at DESC, id DESC) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: idx_comment_reaction_user_created; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_reaction_user_created ON interaction.comment_reaction USING btree (user_id, created_at DESC);


--
-- Name: idx_comment_reply_user; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_reply_user ON interaction.comment USING btree (reply_to_user_id) WHERE (reply_to_user_id IS NOT NULL);


--
-- Name: idx_comment_root_hot; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_root_hot ON interaction.comment USING btree (article_id, pinned DESC, like_count DESC, id DESC) WHERE ((parent_id IS NULL) AND ((status)::text = 'VISIBLE'::text));


--
-- Name: idx_comment_root_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_root_latest ON interaction.comment USING btree (article_id, pinned DESC, id DESC) WHERE ((parent_id IS NULL) AND ((status)::text = 'VISIBLE'::text));


--
-- Name: idx_comment_user_latest; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_user_latest ON interaction.comment USING btree (user_id, status, created_at DESC, id DESC);


--
-- Name: idx_comment_visible_parent_id; Type: INDEX; Schema: interaction; Owner: -
--

CREATE INDEX idx_comment_visible_parent_id ON interaction.comment USING btree (parent_id, id) WHERE (((status)::text = 'VISIBLE'::text) AND (parent_id IS NOT NULL));


--
-- Name: uk_comment_pinned_root_per_article; Type: INDEX; Schema: interaction; Owner: -
--

CREATE UNIQUE INDEX uk_comment_pinned_root_per_article ON interaction.comment USING btree (article_id) WHERE ((pinned = true) AND (parent_id IS NULL));


--
-- Name: idx_wallet_entry_operator_created; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX idx_wallet_entry_operator_created ON ledger.wallet_entry USING btree (operator_user_id, created_at DESC) WHERE (operator_user_id IS NOT NULL);


--
-- Name: idx_wallet_entry_user_asset_created; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX idx_wallet_entry_user_asset_created ON ledger.wallet_entry USING btree (user_id, asset_type, created_at DESC, id DESC);


--
-- Name: idx_chat_conversation_summary_last_message; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_conversation_summary_last_message ON message.chat_conversation_summary USING btree (last_message_id);


--
-- Name: idx_chat_conversation_summary_peer; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_conversation_summary_peer ON message.chat_conversation_summary USING btree (peer_id);


--
-- Name: idx_chat_conversation_summary_user_recent; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_conversation_summary_user_recent ON message.chat_conversation_summary USING btree (user_id, last_message_id DESC) WHERE (hidden_at IS NULL);


--
-- Name: idx_chat_message_conversation_history; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_message_conversation_history ON message.chat_message USING btree (LEAST(sender_id, receiver_id), GREATEST(sender_id, receiver_id), id DESC);


--
-- Name: idx_chat_message_media_asset; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_chat_message_media_asset ON message.chat_message USING btree (media_asset_id) WHERE ((media_asset_id IS NOT NULL) AND (recalled_at IS NULL));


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

CREATE INDEX idx_danmaku_episode_timeline ON message.danmaku USING btree (episode_id, status, video_time_ms, id);


--
-- Name: idx_danmaku_user_created; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_danmaku_user_created ON message.danmaku USING btree (user_id, created_at DESC, id DESC) WHERE (user_id IS NOT NULL);


--
-- Name: idx_message_notification_unread_covering; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_unread_covering ON message.notification USING btree (user_id) INCLUDE (type, actor_id) WHERE (read_at IS NULL);


--
-- Name: idx_message_notification_user; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_user ON message.notification USING btree (user_id, id DESC);


--
-- Name: idx_message_notification_user_interactions; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_user_interactions ON message.notification USING btree (user_id, id DESC) WHERE (actor_id IS NOT NULL);


--
-- Name: idx_message_notification_user_system; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_user_system ON message.notification USING btree (user_id, id DESC) WHERE (actor_id IS NULL);


--
-- Name: idx_message_notification_user_type; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_message_notification_user_type ON message.notification USING btree (user_id, type, id DESC);


--
-- Name: idx_notification_actor; Type: INDEX; Schema: message; Owner: -
--

CREATE INDEX idx_notification_actor ON message.notification USING btree (actor_id) WHERE (actor_id IS NOT NULL);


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
-- Name: uk_chat_message_client_id; Type: INDEX; Schema: message; Owner: -
--

CREATE UNIQUE INDEX uk_chat_message_client_id ON message.chat_message USING btree (sender_id, receiver_id, client_id) WHERE (client_id IS NOT NULL);


--
-- Name: uk_message_notification_dedupe; Type: INDEX; Schema: message; Owner: -
--

CREATE UNIQUE INDEX uk_message_notification_dedupe ON message.notification USING btree (dedupe_key) WHERE (dedupe_key IS NOT NULL);


--
-- Name: idx_moderation_report_handled_by; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_moderation_report_handled_by ON moderation.report USING btree (handled_by) WHERE (handled_by IS NOT NULL);


--
-- Name: idx_moderation_report_reporter_latest; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_moderation_report_reporter_latest ON moderation.report USING btree (reporter_id, id DESC);


--
-- Name: idx_moderation_report_reporter_status_latest; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_moderation_report_reporter_status_latest ON moderation.report USING btree (reporter_id, status, id DESC);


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
-- Name: idx_sanction_appeal_reviewed_by; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_sanction_appeal_reviewed_by ON moderation.sanction_appeal USING btree (reviewed_by) WHERE (reviewed_by IS NOT NULL);


--
-- Name: idx_sanction_appeal_sanction; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_sanction_appeal_sanction ON moderation.sanction_appeal USING btree (sanction_id, id DESC);


--
-- Name: idx_sanction_appeal_status; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_sanction_appeal_status ON moderation.sanction_appeal USING btree (status, id DESC);


--
-- Name: idx_sanction_appeal_user; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_sanction_appeal_user ON moderation.sanction_appeal USING btree (user_id, id DESC);


--
-- Name: idx_user_sanction_active; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_user_sanction_active ON moderation.user_sanction USING btree (user_id) WHERE (revoked_at IS NULL);


--
-- Name: idx_user_sanction_history; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_user_sanction_history ON moderation.user_sanction USING btree (user_id, created_at DESC);


--
-- Name: idx_user_sanction_issued_by; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_user_sanction_issued_by ON moderation.user_sanction USING btree (issued_by);


--
-- Name: idx_user_sanction_revoked_by; Type: INDEX; Schema: moderation; Owner: -
--

CREATE INDEX idx_user_sanction_revoked_by ON moderation.user_sanction USING btree (revoked_by) WHERE (revoked_by IS NOT NULL);


--
-- Name: uk_moderation_report_open; Type: INDEX; Schema: moderation; Owner: -
--

CREATE UNIQUE INDEX uk_moderation_report_open ON moderation.report USING btree (target_type, target_id, reporter_id) WHERE ((status)::text = 'OPEN'::text);


--
-- Name: uk_sanction_appeal_pending; Type: INDEX; Schema: moderation; Owner: -
--

CREATE UNIQUE INDEX uk_sanction_appeal_pending ON moderation.sanction_appeal USING btree (sanction_id) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: idx_declared_interest_tag; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_declared_interest_tag ON recommendation.declared_interest USING btree (tag_id);


--
-- Name: idx_dismissed_article_article; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_dismissed_article_article ON recommendation.dismissed_article USING btree (article_id);


--
-- Name: idx_dismissed_article_user_recent; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_dismissed_article_user_recent ON recommendation.dismissed_article USING btree (user_id, dismissed_at DESC, article_id DESC);


--
-- Name: idx_muted_author_author; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_muted_author_author ON recommendation.muted_author USING btree (author_id);


--
-- Name: idx_muted_tag_tag; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_muted_tag_tag ON recommendation.muted_tag USING btree (tag_id);


--
-- Name: idx_view_history_article_recent; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_view_history_article_recent ON recommendation.view_history USING btree (article_id, last_viewed_at DESC, user_id DESC);


--
-- Name: idx_view_history_last_viewed; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_view_history_last_viewed ON recommendation.view_history USING btree (last_viewed_at);


--
-- Name: idx_view_history_user_recent; Type: INDEX; Schema: recommendation; Owner: -
--

CREATE INDEX idx_view_history_user_recent ON recommendation.view_history USING btree (user_id, last_viewed_at DESC, article_id DESC);


--
-- Name: idx_installation_state_initialized_by; Type: INDEX; Schema: system; Owner: -
--

CREATE INDEX idx_installation_state_initialized_by ON system.installation_state USING btree (initialized_by);


--
-- Name: idx_search_index_dirty_poll; Type: INDEX; Schema: system; Owner: -
--

CREATE INDEX idx_search_index_dirty_poll ON system.search_index_dirty USING btree (scope, revision_seq, target_id);


--
-- Name: uk_storage_location_default_upload; Type: INDEX; Schema: system; Owner: -
--

CREATE UNIQUE INDEX uk_storage_location_default_upload ON system.storage_location USING btree (default_upload) WHERE default_upload;


--
-- Name: order_line trg_order_line_sync_product_metrics; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_order_line_sync_product_metrics AFTER INSERT OR DELETE OR UPDATE ON commerce.order_line FOR EACH ROW EXECUTE FUNCTION commerce.trg_sync_metrics_on_order_line();


--
-- Name: product_description_image trg_product_description_live_asset; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_product_description_live_asset BEFORE INSERT OR UPDATE OF asset_id ON commerce.product_description_image FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();


--
-- Name: product_evaluation trg_product_evaluation_sync_product_metrics; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_product_evaluation_sync_product_metrics AFTER INSERT OR DELETE OR UPDATE ON commerce.product_evaluation FOR EACH ROW EXECUTE FUNCTION commerce.trg_sync_metrics_on_product_evaluation();


--
-- Name: product_favorite trg_product_favorite_sync_product_metrics; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_product_favorite_sync_product_metrics AFTER INSERT OR DELETE OR UPDATE ON commerce.product_favorite FOR EACH ROW EXECUTE FUNCTION commerce.trg_sync_metrics_on_product_favorite();


--
-- Name: product_media_asset trg_product_media_live_asset; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_product_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON commerce.product_media_asset FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();


--
-- Name: product_sku trg_product_sku_sync_product_metrics; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_product_sku_sync_product_metrics AFTER INSERT OR DELETE OR UPDATE ON commerce.product_sku FOR EACH ROW EXECUTE FUNCTION commerce.trg_sync_metrics_on_product_sku();


--
-- Name: shop_order trg_shop_order_delete_sync_product_metrics; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_shop_order_delete_sync_product_metrics BEFORE DELETE ON commerce.shop_order FOR EACH ROW EXECUTE FUNCTION commerce.trg_sync_metrics_on_shop_order();


--
-- Name: shop_order trg_shop_order_sync_product_metrics; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_shop_order_sync_product_metrics AFTER INSERT OR UPDATE ON commerce.shop_order FOR EACH ROW EXECUTE FUNCTION commerce.trg_sync_metrics_on_shop_order();


--
-- Name: merchant trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF logo_url ON commerce.merchant FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'logo_url');


--
-- Name: merchant_application trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF extra_fields ON commerce.merchant_application FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'extra_fields');


--
-- Name: order_line trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF image_url ON commerce.order_line FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'image_url');


--
-- Name: order_line_image_review trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF previous_url ON commerce.order_line_image_review FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('order_line_id', 'previous_url');


--
-- Name: product trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF cover_url, video_url, description ON commerce.product FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'cover_url', 'video_url', 'description');


--
-- Name: product_evaluation_image trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF image_url ON commerce.product_evaluation_image FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'image_url');


--
-- Name: product_image trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF image_url ON commerce.product_image FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'image_url');


--
-- Name: product_sku trg_site_media_reference; Type: TRIGGER; Schema: commerce; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF image_url ON commerce.product_sku FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'image_url');


--
-- Name: article article_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER article_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.article FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: article_asset content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.article_asset FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: article_download content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.article_download FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: article_media content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.article_media FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: article_tag content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.article_tag FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: article_taxonomy content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.article_taxonomy FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: gallery_article content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.gallery_article FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: gallery_image content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.gallery_image FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: game_article content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.game_article FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: game_download_link content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.game_download_link FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: game_package content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.game_package FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: game_release content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.game_release FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: literature_article content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.literature_article FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: literature_chapter content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.literature_chapter FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: media_asset content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.media_asset FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: music_article content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.music_article FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: music_lyrics content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.music_lyrics FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: music_track content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.music_track FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: tag content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.tag FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: taxonomy_term content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.taxonomy_term FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: video_article content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.video_article FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: video_episode content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.video_episode FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: video_subtitle content_cache_revision; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER content_cache_revision AFTER INSERT OR DELETE OR UPDATE ON content.video_subtitle FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: game_article game_article_credit_source; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER game_article_credit_source AFTER INSERT OR DELETE OR UPDATE OF developer ON content.game_article FOR EACH ROW EXECUTE FUNCTION content.sync_legacy_article_credit();


--
-- Name: media_upload_session media_upload_cleanup_work; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER media_upload_cleanup_work AFTER UPDATE OF status ON content.media_upload_session FOR EACH ROW EXECUTE FUNCTION content.enqueue_media_upload_cleanup();


--
-- Name: music_article music_article_credit_source; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER music_article_credit_source AFTER INSERT OR DELETE OR UPDATE OF album_artist ON content.music_article FOR EACH ROW EXECUTE FUNCTION content.sync_legacy_article_credit();


--
-- Name: music_track music_track_credit_source; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER music_track_credit_source AFTER INSERT OR UPDATE OF artist ON content.music_track FOR EACH ROW EXECUTE FUNCTION content.sync_legacy_track_credit();


--
-- Name: article_credit trg_article_credit_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_credit_search_dirty AFTER INSERT OR DELETE OR UPDATE OF article_id, credited_name ON content.article_credit FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: article_download trg_article_download_live_asset; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_download_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.article_download FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();


--
-- Name: article_media trg_article_media_live_asset; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.article_media FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();


--
-- Name: article trg_article_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_search_dirty AFTER INSERT OR DELETE OR UPDATE OF author_id, title, summary, search_text, article_type, status, visibility, content_rating, published_at, deleted_at ON content.article FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_search_dirty();


--
-- Name: article_stat trg_article_stat_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_stat_search_dirty AFTER INSERT OR DELETE OR UPDATE OF like_count ON content.article_stat FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: article_tag trg_article_tag_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_tag_search_dirty AFTER INSERT OR DELETE OR UPDATE OF article_id, tag_id ON content.article_tag FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: article_tag trg_article_tag_sync_tag_usage_count; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_article_tag_sync_tag_usage_count AFTER INSERT OR DELETE OR UPDATE ON content.article_tag FOR EACH ROW EXECUTE FUNCTION content.trg_sync_tag_usage_count();


--
-- Name: tag_alias trg_content_tag_alias_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_content_tag_alias_search_dirty AFTER INSERT OR DELETE OR UPDATE ON content.tag_alias FOR EACH ROW EXECUTE FUNCTION system.trg_mark_tag_alias_search_dirty();


--
-- Name: tag trg_content_tag_renamed_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_content_tag_renamed_dirty AFTER UPDATE OF name ON content.tag FOR EACH ROW WHEN (((old.name)::text IS DISTINCT FROM (new.name)::text)) EXECUTE FUNCTION system.trg_mark_content_tag_renamed_dirty();


--
-- Name: tag trg_content_tag_synonyms_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_content_tag_synonyms_dirty AFTER DELETE OR UPDATE OF name, normalized_name ON content.tag FOR EACH ROW EXECUTE FUNCTION system.trg_mark_aliased_tag_synonyms_dirty();


--
-- Name: gallery_article trg_gallery_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_gallery_article_type BEFORE INSERT OR UPDATE OF article_id ON content.gallery_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('GALLERY');


--
-- Name: game_article trg_game_article_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_game_article_search_dirty AFTER INSERT OR DELETE OR UPDATE OF article_id, developer, engine ON content.game_article FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: game_article trg_game_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_game_article_type BEFORE INSERT OR UPDATE OF article_id ON content.game_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('GAME');


--
-- Name: literature_article trg_literature_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_literature_article_type BEFORE INSERT OR UPDATE OF article_id ON content.literature_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('LITERATURE');


--
-- Name: literature_chapter trg_literature_chapter_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_literature_chapter_search_dirty AFTER INSERT OR DELETE OR UPDATE OF article_id, title, search_text, "position" ON content.literature_chapter FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: media_asset trg_media_asset_safe_deletion; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_media_asset_safe_deletion BEFORE UPDATE OF status ON content.media_asset FOR EACH ROW EXECUTE FUNCTION content.guard_media_asset_deletion();


--
-- Name: music_article trg_music_article_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_music_article_search_dirty AFTER INSERT OR DELETE OR UPDATE OF article_id, album_title, album_artist ON content.music_article FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: music_article trg_music_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_music_article_type BEFORE INSERT OR UPDATE OF article_id ON content.music_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('MUSIC');


--
-- Name: music_track trg_music_track_search_dirty; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_music_track_search_dirty AFTER INSERT OR DELETE OR UPDATE OF article_id, title, artist ON content.music_track FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();


--
-- Name: article_revision_media trg_revision_media_live_asset; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_revision_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.article_revision_media FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();


--
-- Name: site_media_reference trg_site_media_live_asset; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_site_media_live_asset BEFORE INSERT OR UPDATE OF asset_id ON content.site_media_reference FOR EACH ROW EXECUTE FUNCTION content.guard_live_media_reference();


--
-- Name: article_asset trg_sync_media_article_asset; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_article_asset AFTER INSERT OR DELETE OR UPDATE ON content.article_asset FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_asset();


--
-- Name: article trg_sync_media_article_cover; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_article_cover AFTER INSERT OR UPDATE OF cover_asset_id ON content.article FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_cover();


--
-- Name: article_download trg_sync_media_article_download; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_article_download AFTER INSERT OR DELETE OR UPDATE ON content.article_download FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_download();


--
-- Name: gallery_image trg_sync_media_gallery_image; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_gallery_image AFTER INSERT OR DELETE OR UPDATE ON content.gallery_image FOR EACH ROW EXECUTE FUNCTION content.sync_media_gallery_image();


--
-- Name: game_package trg_sync_media_game_package; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_game_package AFTER INSERT OR DELETE OR UPDATE ON content.game_package FOR EACH ROW EXECUTE FUNCTION content.sync_media_game_package();


--
-- Name: literature_chapter_image trg_sync_media_literature_chapter_image; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_media_literature_chapter_image AFTER INSERT OR DELETE OR UPDATE ON content.literature_chapter_image FOR EACH ROW EXECUTE FUNCTION content.sync_media_literature_chapter_image();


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
-- Name: article_revision trg_sync_revision_media; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_sync_revision_media AFTER INSERT OR UPDATE OF content ON content.article_revision FOR EACH ROW EXECUTE FUNCTION content.sync_revision_media();


--
-- Name: tag_alias trg_tag_alias_sync_tag_alias_count; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_tag_alias_sync_tag_alias_count AFTER INSERT OR DELETE OR UPDATE ON content.tag_alias FOR EACH ROW EXECUTE FUNCTION content.trg_sync_tag_alias_count();


--
-- Name: taxonomy_term trg_taxonomy_term_hierarchy; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_taxonomy_term_hierarchy BEFORE INSERT OR UPDATE OF parent_id, article_type ON content.taxonomy_term FOR EACH ROW EXECUTE FUNCTION content.enforce_taxonomy_term_hierarchy();


--
-- Name: taxonomy_term trg_taxonomy_term_updated_at; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_taxonomy_term_updated_at BEFORE UPDATE ON content.taxonomy_term FOR EACH ROW EXECUTE FUNCTION content.touch_taxonomy_updated_at();


--
-- Name: video_article trg_video_article_type; Type: TRIGGER; Schema: content; Owner: -
--

CREATE TRIGGER trg_video_article_type BEFORE INSERT OR UPDATE OF article_id ON content.video_article FOR EACH ROW EXECUTE FUNCTION content.enforce_article_extension_type('VIDEO');


--
-- Name: catalog_item trg_site_media_reference; Type: TRIGGER; Schema: decoration; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF image_url ON decoration.catalog_item FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'image_url');


--
-- Name: board trg_forum_board_search_dirty; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_forum_board_search_dirty AFTER UPDATE OF name, status, view_access ON forum.board FOR EACH ROW WHEN ((((old.name)::text IS DISTINCT FROM (new.name)::text) OR ((old.status)::text IS DISTINCT FROM (new.status)::text) OR ((old.view_access)::text IS DISTINCT FROM (new.view_access)::text))) EXECUTE FUNCTION system.trg_mark_forum_board_search_dirty();


--
-- Name: tag trg_forum_tag_renamed_dirty; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_forum_tag_renamed_dirty AFTER UPDATE OF name ON forum.tag FOR EACH ROW WHEN (((old.name)::text IS DISTINCT FROM (new.name)::text)) EXECUTE FUNCTION system.trg_mark_forum_tag_renamed_dirty();


--
-- Name: topic trg_forum_topic_search_dirty; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_forum_topic_search_dirty AFTER INSERT OR DELETE OR UPDATE OF board_id, author_id, title, search_text, status, view_access, last_reply_at ON forum.topic FOR EACH ROW EXECUTE FUNCTION system.trg_mark_forum_topic_search_dirty();


--
-- Name: topic_tag trg_forum_topic_tag_search_dirty; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_forum_topic_tag_search_dirty AFTER INSERT OR DELETE OR UPDATE OF topic_id, tag_id ON forum.topic_tag FOR EACH ROW EXECUTE FUNCTION system.trg_mark_forum_topic_child_search_dirty();


--
-- Name: board trg_site_media_reference; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF icon ON forum.board FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'icon');


--
-- Name: reply trg_site_media_reference; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF content_html ON forum.reply FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'content_html');


--
-- Name: topic trg_site_media_reference; Type: TRIGGER; Schema: forum; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF content_html, cover_image, preview_images ON forum.topic FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'content_html', 'cover_image', 'preview_images');


--
-- Name: user_account author_cache_revision; Type: TRIGGER; Schema: identity; Owner: -
--

CREATE TRIGGER author_cache_revision AFTER DELETE OR UPDATE OF username, nickname, avatar, status ON identity.user_account FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: user_account trg_author_search_dirty_delete; Type: TRIGGER; Schema: identity; Owner: -
--

CREATE TRIGGER trg_author_search_dirty_delete AFTER DELETE ON identity.user_account FOR EACH ROW EXECUTE FUNCTION system.trg_mark_author_search_dirty();


--
-- Name: user_account trg_author_search_dirty_update; Type: TRIGGER; Schema: identity; Owner: -
--

CREATE TRIGGER trg_author_search_dirty_update AFTER UPDATE OF status, nickname, username ON identity.user_account FOR EACH ROW WHEN (((old.status IS DISTINCT FROM new.status) OR ((old.nickname)::text IS DISTINCT FROM (new.nickname)::text) OR ((old.username)::text IS DISTINCT FROM (new.username)::text))) EXECUTE FUNCTION system.trg_mark_author_search_dirty();


--
-- Name: user_account trg_site_media_reference; Type: TRIGGER; Schema: identity; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF avatar, banner ON identity.user_account FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'avatar', 'banner');


--
-- Name: comment trg_comment_two_level_thread; Type: TRIGGER; Schema: interaction; Owner: -
--

CREATE TRIGGER trg_comment_two_level_thread BEFORE INSERT OR UPDATE OF parent_id, article_id ON interaction.comment FOR EACH ROW EXECUTE FUNCTION interaction.enforce_two_level_comment_thread();


--
-- Name: comment trg_site_media_reference; Type: TRIGGER; Schema: interaction; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF content_html ON interaction.comment FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('id', 'content_html');


--
-- Name: chat_message trg_chat_message_sync_conversation_summary; Type: TRIGGER; Schema: message; Owner: -
--

CREATE TRIGGER trg_chat_message_sync_conversation_summary AFTER INSERT ON message.chat_message FOR EACH ROW EXECUTE FUNCTION message.trg_sync_chat_conversation_summary();


--
-- Name: configuration configuration_cache_revision; Type: TRIGGER; Schema: system; Owner: -
--

CREATE TRIGGER configuration_cache_revision AFTER INSERT OR DELETE OR UPDATE ON system.configuration FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('system-config');


--
-- Name: storage_location storage_cache_revision; Type: TRIGGER; Schema: system; Owner: -
--

CREATE TRIGGER storage_cache_revision AFTER INSERT OR DELETE OR UPDATE ON system.storage_location FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');


--
-- Name: configuration trg_site_media_reference; Type: TRIGGER; Schema: system; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF config_value ON system.configuration FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('config_key', 'config_value');


--
-- Name: user_theme trg_site_media_reference; Type: TRIGGER; Schema: theme; Owner: -
--

CREATE TRIGGER trg_site_media_reference AFTER INSERT OR DELETE OR UPDATE OF settings ON theme.user_theme FOR EACH ROW EXECUTE FUNCTION content.sync_site_media_reference('user_id', 'settings');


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
-- Name: checkout_receipt checkout_receipt_buyer_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.checkout_receipt
    ADD CONSTRAINT checkout_receipt_buyer_id_fkey FOREIGN KEY (buyer_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: additional_payment_receipt fk_additional_payment_receipt_attempt; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.additional_payment_receipt
    ADD CONSTRAINT fk_additional_payment_receipt_attempt FOREIGN KEY (payment_attempt_id) REFERENCES commerce.payment_attempt(id) ON DELETE CASCADE;


--
-- Name: additional_recharge_receipt fk_additional_recharge_receipt_recharge; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.additional_recharge_receipt
    ADD CONSTRAINT fk_additional_recharge_receipt_recharge FOREIGN KEY (wallet_recharge_id) REFERENCES commerce.wallet_recharge(id) ON DELETE CASCADE;


--
-- Name: after_sale_event fk_after_sale_event_after_sale; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale_event
    ADD CONSTRAINT fk_after_sale_event_after_sale FOREIGN KEY (after_sale_id) REFERENCES commerce.after_sale(id) ON DELETE CASCADE;


--
-- Name: after_sale_event_evidence fk_after_sale_event_evidence_asset; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale_event_evidence
    ADD CONSTRAINT fk_after_sale_event_evidence_asset FOREIGN KEY (media_asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: after_sale_event_evidence fk_after_sale_event_evidence_event; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale_event_evidence
    ADD CONSTRAINT fk_after_sale_event_evidence_event FOREIGN KEY (event_id) REFERENCES commerce.after_sale_event(id) ON DELETE CASCADE;


--
-- Name: after_sale fk_after_sale_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.after_sale
    ADD CONSTRAINT fk_after_sale_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE RESTRICT;


--
-- Name: cart_item fk_cart_item_sku; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.cart_item
    ADD CONSTRAINT fk_cart_item_sku FOREIGN KEY (sku_id) REFERENCES commerce.product_sku(id) ON DELETE CASCADE;


--
-- Name: cart_item fk_cart_item_user; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.cart_item
    ADD CONSTRAINT fk_cart_item_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: merchant_application fk_merchant_application_applicant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_application
    ADD CONSTRAINT fk_merchant_application_applicant FOREIGN KEY (applicant_user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: merchant_application fk_merchant_application_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_application
    ADD CONSTRAINT fk_merchant_application_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE RESTRICT;


--
-- Name: merchant_application fk_merchant_application_reviewer; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_application
    ADD CONSTRAINT fk_merchant_application_reviewer FOREIGN KEY (reviewer_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: merchant_event fk_merchant_event_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_event
    ADD CONSTRAINT fk_merchant_event_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE CASCADE;


--
-- Name: merchant fk_merchant_owner; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant
    ADD CONSTRAINT fk_merchant_owner FOREIGN KEY (owner_user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: merchant_payout_account fk_merchant_payout_account_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_payout_account
    ADD CONSTRAINT fk_merchant_payout_account_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE CASCADE;


--
-- Name: merchant_return_address fk_merchant_return_address_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_return_address
    ADD CONSTRAINT fk_merchant_return_address_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE CASCADE;


--
-- Name: merchant_settlement fk_merchant_settlement_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_settlement
    ADD CONSTRAINT fk_merchant_settlement_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE RESTRICT;


--
-- Name: merchant_settlement fk_merchant_settlement_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_settlement
    ADD CONSTRAINT fk_merchant_settlement_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE RESTRICT;


--
-- Name: merchant_shipping_policy fk_merchant_shipping_policy_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_shipping_policy
    ADD CONSTRAINT fk_merchant_shipping_policy_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE CASCADE;


--
-- Name: merchant fk_merchant_tier; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant
    ADD CONSTRAINT fk_merchant_tier FOREIGN KEY (tier_code) REFERENCES commerce.merchant_tier(code) ON DELETE RESTRICT;


--
-- Name: merchant_withdrawal fk_merchant_withdrawal_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.merchant_withdrawal
    ADD CONSTRAINT fk_merchant_withdrawal_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE RESTRICT;


--
-- Name: order_event fk_order_event_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_event
    ADD CONSTRAINT fk_order_event_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE CASCADE;


--
-- Name: order_line fk_order_line_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_line
    ADD CONSTRAINT fk_order_line_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE CASCADE;


--
-- Name: order_line fk_order_line_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_line
    ADD CONSTRAINT fk_order_line_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE SET NULL;


--
-- Name: order_line fk_order_line_sku; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_line
    ADD CONSTRAINT fk_order_line_sku FOREIGN KEY (sku_id) REFERENCES commerce.product_sku(id) ON DELETE SET NULL;


--
-- Name: order_shipment fk_order_shipment_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_shipment
    ADD CONSTRAINT fk_order_shipment_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE CASCADE;


--
-- Name: payment_attempt fk_payment_attempt_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_attempt
    ADD CONSTRAINT fk_payment_attempt_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE CASCADE;


--
-- Name: payment_group fk_payment_group_buyer; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_group
    ADD CONSTRAINT fk_payment_group_buyer FOREIGN KEY (buyer_user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: payment_group_order fk_payment_group_order_group; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_group_order
    ADD CONSTRAINT fk_payment_group_order_group FOREIGN KEY (group_id) REFERENCES commerce.payment_group(id) ON DELETE CASCADE;


--
-- Name: payment_group_order fk_payment_group_order_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_group_order
    ADD CONSTRAINT fk_payment_group_order_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE CASCADE;


--
-- Name: product_attribute fk_product_attribute_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_attribute
    ADD CONSTRAINT fk_product_attribute_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product fk_product_category; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product
    ADD CONSTRAINT fk_product_category FOREIGN KEY (category_id) REFERENCES commerce.product_category(id) ON DELETE SET NULL;


--
-- Name: product_category fk_product_category_parent; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_category
    ADD CONSTRAINT fk_product_category_parent FOREIGN KEY (parent_id) REFERENCES commerce.product_category(id) ON DELETE RESTRICT;


--
-- Name: product_discount fk_product_discount_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_discount
    ADD CONSTRAINT fk_product_discount_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product_evaluation fk_product_evaluation_author; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation
    ADD CONSTRAINT fk_product_evaluation_author FOREIGN KEY (author_user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: product_evaluation fk_product_evaluation_hidden_by; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation
    ADD CONSTRAINT fk_product_evaluation_hidden_by FOREIGN KEY (hidden_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: product_evaluation_image fk_product_evaluation_image_evaluation; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation_image
    ADD CONSTRAINT fk_product_evaluation_image_evaluation FOREIGN KEY (evaluation_id) REFERENCES commerce.product_evaluation(id) ON DELETE CASCADE;


--
-- Name: product_evaluation fk_product_evaluation_order_line; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation
    ADD CONSTRAINT fk_product_evaluation_order_line FOREIGN KEY (order_line_id) REFERENCES commerce.order_line(id) ON DELETE CASCADE;


--
-- Name: product_evaluation fk_product_evaluation_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_evaluation
    ADD CONSTRAINT fk_product_evaluation_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product_favorite fk_product_favorite_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_favorite
    ADD CONSTRAINT fk_product_favorite_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product_favorite fk_product_favorite_user; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_favorite
    ADD CONSTRAINT fk_product_favorite_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: product_image fk_product_image_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_image
    ADD CONSTRAINT fk_product_image_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product fk_product_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product
    ADD CONSTRAINT fk_product_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE CASCADE;


--
-- Name: product fk_product_reviewer; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product
    ADD CONSTRAINT fk_product_reviewer FOREIGN KEY (reviewer_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: product_sku fk_product_sku_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_sku
    ADD CONSTRAINT fk_product_sku_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product_storefront_metrics fk_product_storefront_metrics_product; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_storefront_metrics
    ADD CONSTRAINT fk_product_storefront_metrics_product FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: refund fk_refund_after_sale; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.refund
    ADD CONSTRAINT fk_refund_after_sale FOREIGN KEY (after_sale_id) REFERENCES commerce.after_sale(id) ON DELETE RESTRICT;


--
-- Name: refund fk_refund_order; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.refund
    ADD CONSTRAINT fk_refund_order FOREIGN KEY (order_id) REFERENCES commerce.shop_order(id) ON DELETE RESTRICT;


--
-- Name: refund fk_refund_payment_attempt; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.refund
    ADD CONSTRAINT fk_refund_payment_attempt FOREIGN KEY (payment_attempt_id) REFERENCES commerce.payment_attempt(id) ON DELETE RESTRICT;


--
-- Name: shipping_address fk_shipping_address_user; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shipping_address
    ADD CONSTRAINT fk_shipping_address_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: shop_order fk_shop_order_buyer; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shop_order
    ADD CONSTRAINT fk_shop_order_buyer FOREIGN KEY (buyer_user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: shop_order fk_shop_order_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shop_order
    ADD CONSTRAINT fk_shop_order_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE RESTRICT;


--
-- Name: spend_discount fk_spend_discount_merchant; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.spend_discount
    ADD CONSTRAINT fk_spend_discount_merchant FOREIGN KEY (merchant_id) REFERENCES commerce.merchant(id) ON DELETE CASCADE;


--
-- Name: spend_discount_tier fk_spend_discount_tier_discount; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.spend_discount_tier
    ADD CONSTRAINT fk_spend_discount_tier_discount FOREIGN KEY (merchant_id) REFERENCES commerce.spend_discount(merchant_id) ON DELETE CASCADE;


--
-- Name: wallet_recharge fk_wallet_recharge_user; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.wallet_recharge
    ADD CONSTRAINT fk_wallet_recharge_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: order_line_image_review order_line_image_review_order_line_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.order_line_image_review
    ADD CONSTRAINT order_line_image_review_order_line_id_fkey FOREIGN KEY (order_line_id) REFERENCES commerce.order_line(id) ON DELETE CASCADE;


--
-- Name: payment_attempt payment_attempt_import_batch_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.payment_attempt
    ADD CONSTRAINT payment_attempt_import_batch_id_fkey FOREIGN KEY (import_batch_id) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT;


--
-- Name: product_description_image product_description_image_asset_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_description_image
    ADD CONSTRAINT product_description_image_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: product_description_image product_description_image_product_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_description_image
    ADD CONSTRAINT product_description_image_product_id_fkey FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: product_media_asset product_media_asset_asset_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_media_asset
    ADD CONSTRAINT product_media_asset_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: product_media_asset product_media_asset_product_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.product_media_asset
    ADD CONSTRAINT product_media_asset_product_id_fkey FOREIGN KEY (product_id) REFERENCES commerce.product(id) ON DELETE CASCADE;


--
-- Name: shop_order shop_order_import_batch_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.shop_order
    ADD CONSTRAINT shop_order_import_batch_id_fkey FOREIGN KEY (import_batch_id) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT;


--
-- Name: wallet_recharge wallet_recharge_import_batch_id_fkey; Type: FK CONSTRAINT; Schema: commerce; Owner: -
--

ALTER TABLE ONLY commerce.wallet_recharge
    ADD CONSTRAINT wallet_recharge_import_batch_id_fkey FOREIGN KEY (import_batch_id) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT;


--
-- Name: article_credit article_credit_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_credit
    ADD CONSTRAINT article_credit_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_credit article_credit_contributor_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_credit
    ADD CONSTRAINT article_credit_contributor_id_fkey FOREIGN KEY (contributor_id) REFERENCES content.contributor(id) ON DELETE RESTRICT;


--
-- Name: article_download article_download_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_download
    ADD CONSTRAINT article_download_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_download article_download_asset_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_download
    ADD CONSTRAINT article_download_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: article_revision article_revision_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_revision
    ADD CONSTRAINT article_revision_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_revision_media article_revision_media_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_revision_media
    ADD CONSTRAINT article_revision_media_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.article_revision(article_id) ON DELETE CASCADE;


--
-- Name: article_revision_media article_revision_media_asset_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_revision_media
    ADD CONSTRAINT article_revision_media_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: article_trending_score article_trending_score_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_trending_score
    ADD CONSTRAINT article_trending_score_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: article_view_daily article_view_daily_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_view_daily
    ADD CONSTRAINT article_view_daily_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: document document_category_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document
    ADD CONSTRAINT document_category_id_fkey FOREIGN KEY (category_id) REFERENCES content.document_category(id) ON DELETE RESTRICT;


--
-- Name: document document_created_by_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document
    ADD CONSTRAINT document_created_by_fkey FOREIGN KEY (created_by) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: document_image document_image_asset_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_image
    ADD CONSTRAINT document_image_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: document_image document_image_document_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_image
    ADD CONSTRAINT document_image_document_id_fkey FOREIGN KEY (document_id) REFERENCES content.document(id) ON DELETE CASCADE;


--
-- Name: document_route document_route_document_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document_route
    ADD CONSTRAINT document_route_document_id_fkey FOREIGN KEY (document_id) REFERENCES content.document(id) ON DELETE CASCADE;


--
-- Name: document document_updated_by_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.document
    ADD CONSTRAINT document_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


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
-- Name: article_taxonomy fk_article_taxonomy_term; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.article_taxonomy
    ADD CONSTRAINT fk_article_taxonomy_term FOREIGN KEY (term_id, article_type) REFERENCES content.taxonomy_term(id, article_type) ON DELETE RESTRICT;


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
-- Name: game_download_link fk_game_download_link_release; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_download_link
    ADD CONSTRAINT fk_game_download_link_release FOREIGN KEY (release_id, article_id) REFERENCES content.game_release(id, article_id) ON DELETE CASCADE;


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
-- Name: game_package fk_game_package_release; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_package
    ADD CONSTRAINT fk_game_package_release FOREIGN KEY (release_id, article_id) REFERENCES content.game_release(id, article_id) ON DELETE CASCADE;


--
-- Name: hero_pick fk_hero_pick_article_type; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick
    ADD CONSTRAINT fk_hero_pick_article_type FOREIGN KEY (article_id, article_type) REFERENCES content.article(id, article_type) ON DELETE CASCADE;


--
-- Name: literature_article fk_literature_article_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_article
    ADD CONSTRAINT fk_literature_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: literature_reading_progress fk_literature_reading_progress_article; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_reading_progress
    ADD CONSTRAINT fk_literature_reading_progress_article FOREIGN KEY (article_id) REFERENCES content.literature_article(article_id) ON DELETE CASCADE;


--
-- Name: literature_reading_progress fk_literature_reading_progress_chapter; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_reading_progress
    ADD CONSTRAINT fk_literature_reading_progress_chapter FOREIGN KEY (chapter_id) REFERENCES content.literature_chapter(id) ON DELETE CASCADE;


--
-- Name: literature_reading_progress fk_literature_reading_progress_user; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_reading_progress
    ADD CONSTRAINT fk_literature_reading_progress_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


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
-- Name: tag_alias fk_tag_alias_canonical; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias
    ADD CONSTRAINT fk_tag_alias_canonical FOREIGN KEY (canonical_tag_id) REFERENCES content.tag(id) ON DELETE RESTRICT;


--
-- Name: tag_alias fk_tag_alias_created_by; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias
    ADD CONSTRAINT fk_tag_alias_created_by FOREIGN KEY (created_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: tag_alias_exclusion fk_tag_alias_exclusion_created_by; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias_exclusion
    ADD CONSTRAINT fk_tag_alias_exclusion_created_by FOREIGN KEY (created_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: tag_alias_exclusion fk_tag_alias_exclusion_high; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias_exclusion
    ADD CONSTRAINT fk_tag_alias_exclusion_high FOREIGN KEY (tag_high_id) REFERENCES content.tag(id) ON DELETE CASCADE;


--
-- Name: tag_alias_exclusion fk_tag_alias_exclusion_low; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias_exclusion
    ADD CONSTRAINT fk_tag_alias_exclusion_low FOREIGN KEY (tag_low_id) REFERENCES content.tag(id) ON DELETE CASCADE;


--
-- Name: tag_alias fk_tag_alias_tag; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.tag_alias
    ADD CONSTRAINT fk_tag_alias_tag FOREIGN KEY (tag_id) REFERENCES content.tag(id) ON DELETE CASCADE;


--
-- Name: taxonomy_term fk_taxonomy_term_parent; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.taxonomy_term
    ADD CONSTRAINT fk_taxonomy_term_parent FOREIGN KEY (parent_id, article_type) REFERENCES content.taxonomy_term(id, article_type) ON DELETE RESTRICT;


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
-- Name: game_release game_release_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.game_release
    ADD CONSTRAINT game_release_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.game_article(article_id) ON DELETE CASCADE;


--
-- Name: hero_pick hero_pick_article_type_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick
    ADD CONSTRAINT hero_pick_article_type_fkey FOREIGN KEY (article_type) REFERENCES content.hero_pick_channel(article_type);


--
-- Name: hero_pick_channel hero_pick_channel_updated_by_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick_channel
    ADD CONSTRAINT hero_pick_channel_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: hero_pick hero_pick_updated_by_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.hero_pick
    ADD CONSTRAINT hero_pick_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: literature_chapter literature_chapter_article_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_chapter
    ADD CONSTRAINT literature_chapter_article_id_fkey FOREIGN KEY (article_id) REFERENCES content.literature_article(article_id) ON DELETE CASCADE;


--
-- Name: literature_chapter_image literature_chapter_image_asset_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_chapter_image
    ADD CONSTRAINT literature_chapter_image_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: literature_chapter_image literature_chapter_image_chapter_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.literature_chapter_image
    ADD CONSTRAINT literature_chapter_image_chapter_id_fkey FOREIGN KEY (chapter_id) REFERENCES content.literature_chapter(id) ON DELETE CASCADE;


--
-- Name: lyrics_credit lyrics_credit_contributor_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.lyrics_credit
    ADD CONSTRAINT lyrics_credit_contributor_id_fkey FOREIGN KEY (contributor_id) REFERENCES content.contributor(id) ON DELETE RESTRICT;


--
-- Name: lyrics_credit lyrics_credit_lyrics_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.lyrics_credit
    ADD CONSTRAINT lyrics_credit_lyrics_id_fkey FOREIGN KEY (lyrics_id) REFERENCES content.music_lyrics(id) ON DELETE CASCADE;


--
-- Name: media_asset_deletion media_asset_deletion_asset_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_asset_deletion
    ADD CONSTRAINT media_asset_deletion_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE CASCADE;


--
-- Name: media_upload_part_lease media_upload_part_lease_session_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_part_lease
    ADD CONSTRAINT media_upload_part_lease_session_id_fkey FOREIGN KEY (session_id) REFERENCES content.media_upload_session(session_id) ON DELETE CASCADE;


--
-- Name: media_upload_work media_upload_work_session_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.media_upload_work
    ADD CONSTRAINT media_upload_work_session_id_fkey FOREIGN KEY (session_id) REFERENCES content.media_upload_session(session_id) ON DELETE CASCADE;


--
-- Name: site_media_reference site_media_reference_asset_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.site_media_reference
    ADD CONSTRAINT site_media_reference_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


--
-- Name: subtitle_credit subtitle_credit_contributor_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.subtitle_credit
    ADD CONSTRAINT subtitle_credit_contributor_id_fkey FOREIGN KEY (contributor_id) REFERENCES content.contributor(id) ON DELETE RESTRICT;


--
-- Name: subtitle_credit subtitle_credit_subtitle_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.subtitle_credit
    ADD CONSTRAINT subtitle_credit_subtitle_id_fkey FOREIGN KEY (subtitle_id) REFERENCES content.video_subtitle(id) ON DELETE CASCADE;


--
-- Name: track_credit track_credit_contributor_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.track_credit
    ADD CONSTRAINT track_credit_contributor_id_fkey FOREIGN KEY (contributor_id) REFERENCES content.contributor(id) ON DELETE RESTRICT;


--
-- Name: track_credit track_credit_track_id_fkey; Type: FK CONSTRAINT; Schema: content; Owner: -
--

ALTER TABLE ONLY content.track_credit
    ADD CONSTRAINT track_credit_track_id_fkey FOREIGN KEY (track_id) REFERENCES content.music_track(id) ON DELETE CASCADE;


--
-- Name: equipped_item fk_equipped_item_catalog_item; Type: FK CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.equipped_item
    ADD CONSTRAINT fk_equipped_item_catalog_item FOREIGN KEY (item_id, kind) REFERENCES decoration.catalog_item(id, kind);


--
-- Name: equipped_item fk_equipped_item_owned_item; Type: FK CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.equipped_item
    ADD CONSTRAINT fk_equipped_item_owned_item FOREIGN KEY (user_id, item_id) REFERENCES decoration.owned_item(user_id, item_id) ON DELETE CASCADE;


--
-- Name: owned_item fk_owned_item_catalog_item; Type: FK CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.owned_item
    ADD CONSTRAINT fk_owned_item_catalog_item FOREIGN KEY (item_id) REFERENCES decoration.catalog_item(id) ON DELETE RESTRICT;


--
-- Name: owned_item fk_owned_item_user; Type: FK CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.owned_item
    ADD CONSTRAINT fk_owned_item_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: purchase fk_purchase_catalog_item; Type: FK CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.purchase
    ADD CONSTRAINT fk_purchase_catalog_item FOREIGN KEY (item_id) REFERENCES decoration.catalog_item(id) ON DELETE RESTRICT;


--
-- Name: purchase fk_purchase_user; Type: FK CONSTRAINT; Schema: decoration; Owner: -
--

ALTER TABLE ONLY decoration.purchase
    ADD CONSTRAINT fk_purchase_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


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
-- Name: board_follow fk_forum_board_follow_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_follow
    ADD CONSTRAINT fk_forum_board_follow_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: board fk_forum_board_last_topic; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board
    ADD CONSTRAINT fk_forum_board_last_topic FOREIGN KEY (last_topic_id) REFERENCES forum.topic(id) ON DELETE SET NULL;


--
-- Name: board_moderator fk_forum_board_moderator_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.board_moderator
    ADD CONSTRAINT fk_forum_board_moderator_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: moderator_application fk_forum_moderator_application_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.moderator_application
    ADD CONSTRAINT fk_forum_moderator_application_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: poll_option fk_forum_poll_option_poll; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_option
    ADD CONSTRAINT fk_forum_poll_option_poll FOREIGN KEY (poll_id) REFERENCES forum.poll(id) ON DELETE CASCADE;


--
-- Name: poll_vote fk_forum_poll_vote_option_poll; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_vote
    ADD CONSTRAINT fk_forum_poll_vote_option_poll FOREIGN KEY (option_id, poll_id) REFERENCES forum.poll_option(id, poll_id) ON DELETE CASCADE;


--
-- Name: poll_vote fk_forum_poll_vote_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll_vote
    ADD CONSTRAINT fk_forum_poll_vote_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: reply fk_forum_reply_author; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply
    ADD CONSTRAINT fk_forum_reply_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: reply_reaction fk_forum_reply_reaction_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply_reaction
    ADD CONSTRAINT fk_forum_reply_reaction_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: reply fk_forum_reply_to_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.reply
    ADD CONSTRAINT fk_forum_reply_to_user FOREIGN KEY (reply_to_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: topic fk_forum_topic_author; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic
    ADD CONSTRAINT fk_forum_topic_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: topic_favorite fk_forum_topic_favorite_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_favorite
    ADD CONSTRAINT fk_forum_topic_favorite_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: topic fk_forum_topic_last_reply_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic
    ADD CONSTRAINT fk_forum_topic_last_reply_user FOREIGN KEY (last_reply_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: topic_score fk_forum_topic_score_user; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.topic_score
    ADD CONSTRAINT fk_forum_topic_score_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: home_highlight home_highlight_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.home_highlight
    ADD CONSTRAINT home_highlight_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id) ON DELETE SET NULL;


--
-- Name: home_highlight home_highlight_updated_by_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.home_highlight
    ADD CONSTRAINT home_highlight_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: moderator_application moderator_application_board_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.moderator_application
    ADD CONSTRAINT moderator_application_board_id_fkey FOREIGN KEY (board_id) REFERENCES forum.board(id) ON DELETE CASCADE;


--
-- Name: poll poll_topic_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.poll
    ADD CONSTRAINT poll_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES forum.topic(id);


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
-- Name: subject_discovery_summary subject_discovery_summary_tag_id_fkey; Type: FK CONSTRAINT; Schema: forum; Owner: -
--

ALTER TABLE ONLY forum.subject_discovery_summary
    ADD CONSTRAINT subject_discovery_summary_tag_id_fkey FOREIGN KEY (tag_id) REFERENCES forum.tag(id) ON DELETE CASCADE;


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
-- Name: api_application api_application_owner_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.api_application
    ADD CONSTRAINT api_application_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: api_application_redirect_uri api_application_redirect_uri_application_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.api_application_redirect_uri
    ADD CONSTRAINT api_application_redirect_uri_application_id_fkey FOREIGN KEY (application_id) REFERENCES identity.api_application(id) ON DELETE CASCADE;


--
-- Name: auth_session auth_session_application_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.auth_session
    ADD CONSTRAINT auth_session_application_id_fkey FOREIGN KEY (application_id) REFERENCES identity.api_application(id) ON DELETE CASCADE;


--
-- Name: content_access_pass_purchase content_access_pass_purchase_import_batch_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_purchase
    ADD CONSTRAINT content_access_pass_purchase_import_batch_id_fkey FOREIGN KEY (import_batch_id) REFERENCES system.data_import_batch(id) ON DELETE RESTRICT;


--
-- Name: auth_session fk_auth_session_replaced_by; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.auth_session
    ADD CONSTRAINT fk_auth_session_replaced_by FOREIGN KEY (replaced_by_id) REFERENCES identity.auth_session(id) ON DELETE CASCADE;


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
-- Name: content_access_pass_purchase fk_content_access_pass_purchase_plan; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_purchase
    ADD CONSTRAINT fk_content_access_pass_purchase_plan FOREIGN KEY (plan_id) REFERENCES identity.content_access_pass_plan(id) ON DELETE RESTRICT;


--
-- Name: content_access_pass_purchase fk_content_access_pass_purchase_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.content_access_pass_purchase
    ADD CONSTRAINT fk_content_access_pass_purchase_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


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
-- Name: email_verification fk_email_verification_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.email_verification
    ADD CONSTRAINT fk_email_verification_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: external_account fk_external_account_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.external_account
    ADD CONSTRAINT fk_external_account_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: personal_access_token fk_personal_access_token_session_user; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.personal_access_token
    ADD CONSTRAINT fk_personal_access_token_session_user FOREIGN KEY (session_id, user_id) REFERENCES identity.auth_session(id, user_id) ON DELETE CASCADE;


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
-- Name: oauth_authorization_code oauth_authorization_code_application_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.oauth_authorization_code
    ADD CONSTRAINT oauth_authorization_code_application_id_fkey FOREIGN KEY (application_id) REFERENCES identity.api_application(id) ON DELETE CASCADE;


--
-- Name: oauth_authorization_code oauth_authorization_code_user_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.oauth_authorization_code
    ADD CONSTRAINT oauth_authorization_code_user_id_fkey FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: oauth_user_grant oauth_user_grant_application_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.oauth_user_grant
    ADD CONSTRAINT oauth_user_grant_application_id_fkey FOREIGN KEY (application_id) REFERENCES identity.api_application(id) ON DELETE CASCADE;


--
-- Name: oauth_user_grant oauth_user_grant_user_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.oauth_user_grant
    ADD CONSTRAINT oauth_user_grant_user_id_fkey FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: personal_access_token personal_access_token_user_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.personal_access_token
    ADD CONSTRAINT personal_access_token_user_id_fkey FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: user_block user_block_blocked_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_block
    ADD CONSTRAINT user_block_blocked_id_fkey FOREIGN KEY (blocked_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: user_block user_block_blocker_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_block
    ADD CONSTRAINT user_block_blocker_id_fkey FOREIGN KEY (blocker_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: user_privacy_settings user_privacy_settings_user_id_fkey; Type: FK CONSTRAINT; Schema: identity; Owner: -
--

ALTER TABLE ONLY identity.user_privacy_settings
    ADD CONSTRAINT user_privacy_settings_user_id_fkey FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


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
-- Name: comment fk_interaction_comment_deleted_by; Type: FK CONSTRAINT; Schema: interaction; Owner: -
--

ALTER TABLE ONLY interaction.comment
    ADD CONSTRAINT fk_interaction_comment_deleted_by FOREIGN KEY (deleted_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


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
-- Name: chat_conversation_summary fk_chat_conversation_summary_last_message; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_conversation_summary
    ADD CONSTRAINT fk_chat_conversation_summary_last_message FOREIGN KEY (last_message_id) REFERENCES message.chat_message(id) ON DELETE CASCADE;


--
-- Name: chat_conversation_summary fk_chat_conversation_summary_peer; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_conversation_summary
    ADD CONSTRAINT fk_chat_conversation_summary_peer FOREIGN KEY (peer_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: chat_conversation_summary fk_chat_conversation_summary_user; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_conversation_summary
    ADD CONSTRAINT fk_chat_conversation_summary_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: chat_message fk_chat_message_media_asset; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.chat_message
    ADD CONSTRAINT fk_chat_message_media_asset FOREIGN KEY (media_asset_id) REFERENCES content.media_asset(id) ON DELETE RESTRICT;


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
-- Name: notification fk_notification_actor; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.notification
    ADD CONSTRAINT fk_notification_actor FOREIGN KEY (actor_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: notification_preference fk_notification_preference_user; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.notification_preference
    ADD CONSTRAINT fk_notification_preference_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: notification fk_notification_recipient; Type: FK CONSTRAINT; Schema: message; Owner: -
--

ALTER TABLE ONLY message.notification
    ADD CONSTRAINT fk_notification_recipient FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: report fk_report_handled_by; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.report
    ADD CONSTRAINT fk_report_handled_by FOREIGN KEY (handled_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: report fk_report_reporter; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.report
    ADD CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: sanction_appeal fk_sanction_appeal_reviewed_by; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.sanction_appeal
    ADD CONSTRAINT fk_sanction_appeal_reviewed_by FOREIGN KEY (reviewed_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: sanction_appeal fk_sanction_appeal_sanction; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.sanction_appeal
    ADD CONSTRAINT fk_sanction_appeal_sanction FOREIGN KEY (sanction_id) REFERENCES moderation.user_sanction(id) ON DELETE RESTRICT;


--
-- Name: sanction_appeal fk_sanction_appeal_user; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.sanction_appeal
    ADD CONSTRAINT fk_sanction_appeal_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: user_sanction fk_user_sanction_issued_by; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.user_sanction
    ADD CONSTRAINT fk_user_sanction_issued_by FOREIGN KEY (issued_by) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: user_sanction fk_user_sanction_revoked_by; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.user_sanction
    ADD CONSTRAINT fk_user_sanction_revoked_by FOREIGN KEY (revoked_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: user_sanction fk_user_sanction_user; Type: FK CONSTRAINT; Schema: moderation; Owner: -
--

ALTER TABLE ONLY moderation.user_sanction
    ADD CONSTRAINT fk_user_sanction_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;


--
-- Name: declared_interest fk_declared_interest_tag; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.declared_interest
    ADD CONSTRAINT fk_declared_interest_tag FOREIGN KEY (tag_id) REFERENCES content.tag(id) ON DELETE CASCADE;


--
-- Name: declared_interest fk_declared_interest_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.declared_interest
    ADD CONSTRAINT fk_declared_interest_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: dismissed_article fk_dismissed_article_article; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.dismissed_article
    ADD CONSTRAINT fk_dismissed_article_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: dismissed_article fk_dismissed_article_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.dismissed_article
    ADD CONSTRAINT fk_dismissed_article_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: interest_onboarding fk_interest_onboarding_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.interest_onboarding
    ADD CONSTRAINT fk_interest_onboarding_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: interest_option fk_interest_option_tag; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.interest_option
    ADD CONSTRAINT fk_interest_option_tag FOREIGN KEY (tag_id) REFERENCES content.tag(id) ON DELETE CASCADE;


--
-- Name: muted_author fk_muted_author_author; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.muted_author
    ADD CONSTRAINT fk_muted_author_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: muted_author fk_muted_author_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.muted_author
    ADD CONSTRAINT fk_muted_author_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: muted_tag fk_muted_tag_tag; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.muted_tag
    ADD CONSTRAINT fk_muted_tag_tag FOREIGN KEY (tag_id) REFERENCES content.tag(id) ON DELETE CASCADE;


--
-- Name: muted_tag fk_muted_tag_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.muted_tag
    ADD CONSTRAINT fk_muted_tag_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: privacy_setting fk_privacy_setting_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.privacy_setting
    ADD CONSTRAINT fk_privacy_setting_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: view_history fk_view_history_article; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.view_history
    ADD CONSTRAINT fk_view_history_article FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE CASCADE;


--
-- Name: view_history fk_view_history_user; Type: FK CONSTRAINT; Schema: recommendation; Owner: -
--

ALTER TABLE ONLY recommendation.view_history
    ADD CONSTRAINT fk_view_history_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- Name: installation_state installation_state_initialized_by_fkey; Type: FK CONSTRAINT; Schema: system; Owner: -
--

ALTER TABLE ONLY system.installation_state
    ADD CONSTRAINT installation_state_initialized_by_fkey FOREIGN KEY (initialized_by) REFERENCES identity.user_account(id) ON DELETE SET NULL;


--
-- Name: user_theme fk_user_theme_user; Type: FK CONSTRAINT; Schema: theme; Owner: -
--

ALTER TABLE ONLY theme.user_theme
    ADD CONSTRAINT fk_user_theme_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;


--
-- PostgreSQL database dump complete
--



--
-- 迁移播下的种子行（空库迁移后仍有数据的表）
--

--
-- PostgreSQL database dump
--


-- Dumped from database version 19.0 (Debian 19.0-2.pgdg13+1)
-- Dumped by pg_dump version 19.0 (Debian 19.0-2.pgdg13+1)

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
-- Data for Name: merchant_tier; Type: TABLE DATA; Schema: commerce; Owner: -
--

INSERT INTO commerce.merchant_tier (code, display_name, commission_rate, description, "position", created_at, updated_at, version) VALUES ('STANDARD', '标准商户', 0.0500, '默认费率，新入驻商户的初始分级。', 0, '2027-01-02 20:07:00.084459+00', '2027-01-02 20:07:00.084459+00', 0);


--
-- Data for Name: document_category; Type: TABLE DATA; Schema: content; Owner: -
--

INSERT INTO content.document_category (id, slug, title, description, "position", version, created_at, updated_at) VALUES (1, 'start', '开始使用', '账号注册登录、五大分区导览、搜索查找、个人中心与主题装扮。', 0, 0, '2027-01-02 20:07:01.577146+00', '2027-01-02 20:07:02.376608+00');
INSERT INTO content.document_category (id, slug, title, description, "position", version, created_at, updated_at) VALUES (2, 'creation', '创作与资源', '五大分区投稿要求、电子书自动分章导入、正文排版工具与素材库管理。', 1, 0, '2027-01-02 20:07:01.577146+00', '2027-01-02 20:07:02.376608+00');
INSERT INTO content.document_category (id, slug, title, description, "position", version, created_at, updated_at) VALUES (3, 'community', '社区交流', '论坛版块导航、问答与投票帖、发帖排版、版主自治与交流准则。', 2, 0, '2027-01-02 20:07:01.577146+00', '2027-01-02 20:07:02.376608+00');
INSERT INTO content.document_category (id, slug, title, description, "position", version, created_at, updated_at) VALUES (6, 'commerce', '商城与商户', '周边商城选购、订单与售后保障、商户入驻开店及店铺日常履约。', 3, 0, '2027-01-02 20:07:02.376608+00', '2027-01-02 20:07:02.376608+00');
INSERT INTO content.document_category (id, slug, title, description, "position", version, created_at, updated_at) VALUES (5, 'developers', '开发者与开放接口', '开放 API 标准契约、个人令牌与 OAuth 2.0 授权接入、业务调用指引与在线接口目录。', 4, 0, '2027-01-02 20:07:02.2454+00', '2027-01-02 20:07:02.376608+00');
INSERT INTO content.document_category (id, slug, title, description, "position", version, created_at, updated_at) VALUES (4, 'about', '关于我们', '认识马国记忆项目愿景、隐私保护规则与用户服务协议。', 5, 0, '2027-01-02 20:07:01.577146+00', '2027-01-02 20:07:02.376608+00');


--
-- Data for Name: hero_pick_channel; Type: TABLE DATA; Schema: content; Owner: -
--

INSERT INTO content.hero_pick_channel (article_type, version, updated_by, updated_at) VALUES ('VIDEO', 0, NULL, '2027-01-02 20:07:01.801457+00');
INSERT INTO content.hero_pick_channel (article_type, version, updated_by, updated_at) VALUES ('MUSIC', 0, NULL, '2027-01-02 20:07:01.801457+00');
INSERT INTO content.hero_pick_channel (article_type, version, updated_by, updated_at) VALUES ('LITERATURE', 0, NULL, '2027-01-02 20:07:01.801457+00');
INSERT INTO content.hero_pick_channel (article_type, version, updated_by, updated_at) VALUES ('GALLERY', 0, NULL, '2027-01-02 20:07:01.801457+00');
INSERT INTO content.hero_pick_channel (article_type, version, updated_by, updated_at) VALUES ('GAME', 0, NULL, '2027-01-02 20:07:01.801457+00');


--
-- Data for Name: taxonomy_term; Type: TABLE DATA; Schema: content; Owner: -
--

INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (1, 'parody', '鬼畜与搞笑短剧', 'Parodies, Memes & YTP', NULL, NULL, true, 60, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'VIDEO', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (2, 'documentary', '文化纪实与节目', 'Documentaries & Fandom', NULL, NULL, true, 50, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'VIDEO', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (3, 'dramas', '有声剧与漫画配音', 'Audio Dramas & Comic Dubs', NULL, NULL, true, 40, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'VIDEO', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (4, 'pmv', '音乐剪辑（PMV / AMV）', 'Pony Music Videos', NULL, NULL, true, 30, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'VIDEO', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (5, '3d-animations', '3D 与 SFM 动画', '3D, SFM & MMD', NULL, NULL, true, 20, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'VIDEO', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (6, 'animations', '2D 动画与手书', '2D Animations & Animatics', NULL, NULL, true, 10, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'VIDEO', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (7, 'albums', '同人专辑与合辑', 'Community Compilations', NULL, NULL, true, 60, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'MUSIC', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (8, 'remixes', '官方曲改编与混音', 'Official Song Remixes & Covers', NULL, NULL, true, 50, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'MUSIC', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (9, 'vocal-pop', '流行与独立民谣', 'Acoustic, Pop & Vocal', NULL, NULL, true, 40, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'MUSIC', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (10, 'orchestral', '交响与影视原声', 'Orchestral & Cinematic', NULL, NULL, true, 30, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'MUSIC', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (11, 'rock-metal', '摇滚与金属', 'Rock, Punk & Metal', NULL, NULL, true, 20, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'MUSIC', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (12, 'electronic', '电子乐与 Bronystep', 'EDM, Dubstep & Bronystep', NULL, NULL, true, 10, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'MUSIC', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (13, 'short-stories', '短篇与微小说', 'Short Stories & One-shots', NULL, NULL, true, 60, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'LITERATURE', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (14, 'crossover', '跨界与人类穿越', 'Crossover & Human (HiE)', NULL, NULL, true, 50, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'LITERATURE', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (15, 'alternate-universe', '平行宇宙与废土（AU）', 'AU & Fallout: Equestria', NULL, NULL, true, 40, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'LITERATURE', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (16, 'romance', '情感与羁绊（Shipping）', 'Romance & Relationships', NULL, NULL, true, 30, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'LITERATURE', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (17, 'adventure', '冒险与史诗', 'Adventure & Epic', NULL, NULL, true, 20, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'LITERATURE', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (18, 'slice-of-life', '日常与温情', 'Slice of Life & Comedy', NULL, NULL, true, 10, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'LITERATURE', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (19, 'casual-arcade', '休闲与益智街机', 'Casual, Puzzle & Arcade', NULL, NULL, true, 50, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GAME', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (20, 'strategy-mod', '策略与大型游戏模组', 'Strategy & Total Conversions', NULL, NULL, true, 40, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GAME', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (21, 'visual-novels', '视觉小说与文字冒险', 'Visual Novels & Interactive', NULL, NULL, true, 30, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GAME', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (22, 'rpg-adventure', '角色扮演与探索（RPG）', 'RPG & Adventure', NULL, NULL, true, 20, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GAME', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (23, 'action-fighting', '动作与格斗对决', 'Action, Fighting & Platformer', NULL, NULL, true, 10, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GAME', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (24, 'emotes', '表情与周边工艺', 'Emotes & Crafts', NULL, NULL, true, 50, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GALLERY', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (25, 'vectors', '矢量与设计素材', 'Vectors & Pixel Art', NULL, NULL, true, 40, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GALLERY', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (26, 'concepts', 'OC 与角色设定', 'Characters & OCs', NULL, NULL, true, 30, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GALLERY', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (27, 'comics', '连环漫画', 'Comics & Strips', NULL, NULL, true, 20, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GALLERY', NULL);
INSERT INTO content.taxonomy_term (id, term_key, name_zh, name_en, description, parent_id, active, "position", created_at, updated_at, article_type, icon) VALUES (28, 'illustrations', '单幅插画', 'Standalone Illustrations', NULL, NULL, true, 10, '2027-01-02 20:06:59.818558+00', '2027-01-02 20:07:02.419104+00', 'GALLERY', NULL);


--
-- Data for Name: board_category; Type: TABLE DATA; Schema: forum; Owner: -
--

INSERT INTO forum.board_category (id, slug, name, sort, created_at, updated_at) VALUES (1, 'general', '综合交流', 10, '2027-01-02 20:06:59.643911+00', '2027-01-02 20:06:59.643911+00');
INSERT INTO forum.board_category (id, slug, name, sort, created_at, updated_at) VALUES (2, 'pony', '小马交流', 20, '2027-01-02 20:06:59.643911+00', '2027-01-02 20:06:59.643911+00');
INSERT INTO forum.board_category (id, slug, name, sort, created_at, updated_at) VALUES (3, 'feedback', '网站反馈', 30, '2027-01-02 20:06:59.643911+00', '2027-01-02 20:06:59.643911+00');
INSERT INTO forum.board_category (id, slug, name, sort, created_at, updated_at) VALUES (4, 'notice', '站点公告', 40, '2027-01-02 20:06:59.643911+00', '2027-01-02 20:06:59.643911+00');


--
-- Data for Name: board; Type: TABLE DATA; Schema: forum; Owner: -
--

INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (1, 'newcomer', '新人报道', '初来乍到，先来打个招呼吧', 'i-lucide-hand-metal', 10, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 1, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (2, 'general-chat', '摸鱼交流', '日常闲聊，放松摸鱼', 'i-lucide-coffee', 20, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 1, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (3, 'water', '聊天灌水', '天南海北，畅所欲言', 'i-lucide-waves', 30, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 1, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (4, 'canon-talk', '正剧交流', '关于正剧剧情的讨论与考据', 'i-lucide-clapperboard', 40, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 2, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (5, 'pony-tips', '小马经验杂谈', '圈内经验、创作技巧与资源杂谈', 'i-lucide-lightbulb', 50, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 2, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (6, 'experience', '体验分享', '使用体验与心得分享', 'i-lucide-messages-square', 60, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 3, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (7, 'bug-report', 'BUG提交', '站点问题反馈，请附带复现步骤', 'i-lucide-bug', 70, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 3, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (8, 'feature-request', '需求提交', '想要的新功能都可以在这里提', 'i-lucide-inbox', 80, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 3, 'PUBLIC', 'SIGNIN');
INSERT INTO forum.board (id, slug, name, description, icon, sort, status, topic_count, reply_count, last_topic_id, last_active_at, created_at, updated_at, follow_count, category_id, view_access, post_access) VALUES (9, 'site-affairs', '站务相关', '公告、规则与站务处理', 'i-lucide-landmark', 90, 'ACTIVE', 0, 0, NULL, NULL, '2027-01-02 20:06:59.343397+00', '2027-01-02 20:06:59.343397+00', 0, 4, 'PUBLIC', 'SIGNIN');


--
-- Data for Name: home_highlight; Type: TABLE DATA; Schema: forum; Owner: -
--

INSERT INTO forum.home_highlight ("position", topic_id, recommendation, enabled, starts_at, ends_at, version, updated_by, updated_at) VALUES (1, NULL, '', false, NULL, NULL, 0, NULL, '2027-01-02 20:07:01.749999+00');
INSERT INTO forum.home_highlight ("position", topic_id, recommendation, enabled, starts_at, ends_at, version, updated_by, updated_at) VALUES (2, NULL, '', false, NULL, NULL, 0, NULL, '2027-01-02 20:07:01.749999+00');
INSERT INTO forum.home_highlight ("position", topic_id, recommendation, enabled, starts_at, ends_at, version, updated_by, updated_at) VALUES (3, NULL, '', false, NULL, NULL, 0, NULL, '2027-01-02 20:07:01.749999+00');
INSERT INTO forum.home_highlight ("position", topic_id, recommendation, enabled, starts_at, ends_at, version, updated_by, updated_at) VALUES (4, NULL, '', false, NULL, NULL, 0, NULL, '2027-01-02 20:07:01.749999+00');
INSERT INTO forum.home_highlight ("position", topic_id, recommendation, enabled, starts_at, ends_at, version, updated_by, updated_at) VALUES (5, NULL, '', false, NULL, NULL, 0, NULL, '2027-01-02 20:07:01.749999+00');


--
-- Data for Name: hot_score_refresh; Type: TABLE DATA; Schema: forum; Owner: -
--

INSERT INTO forum.hot_score_refresh (singleton, cursor_id, peak, score_at, next_run_at) VALUES (1, 0, 10, '2027-01-02 20:06:59.982332+00', '2027-01-02 20:06:59.982332+00');


--
-- Data for Name: level_rule; Type: TABLE DATA; Schema: growth; Owner: -
--

INSERT INTO growth.level_rule (id, icon, level, min_exp, name, privileges) VALUES (1, NULL, 1, 0, '新驻', NULL);
INSERT INTO growth.level_rule (id, icon, level, min_exp, name, privileges) VALUES (2, NULL, 2, 1000, '常驻', NULL);
INSERT INTO growth.level_rule (id, icon, level, min_exp, name, privileges) VALUES (3, NULL, 3, 3000, '资深', NULL);
INSERT INTO growth.level_rule (id, icon, level, min_exp, name, privileges) VALUES (4, NULL, 4, 6000, '核心', NULL);
INSERT INTO growth.level_rule (id, icon, level, min_exp, name, privileges) VALUES (5, NULL, 5, 10000, '传奇', NULL);


--
-- Data for Name: sign_in_config; Type: TABLE DATA; Schema: growth; Owner: -
--

INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (1, 1, NULL, false, 5, 5);
INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (2, 2, NULL, false, 5, 5);
INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (3, 3, NULL, false, 5, 5);
INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (4, 4, NULL, false, 5, 5);
INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (5, 5, NULL, false, 5, 5);
INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (6, 6, NULL, false, 5, 5);
INSERT INTO growth.sign_in_config (id, day_number, extra_reward, is_cycle_end, reward_exp, reward_points) VALUES (7, 7, NULL, true, 15, 15);


--
-- Data for Name: task_rule; Type: TABLE DATA; Schema: growth; Owner: -
--

INSERT INTO growth.task_rule (id, daily_limit, description, exp_reward, is_active, name, points_reward, task_code, type) VALUES (1, 5, '在社区讨论发布一篇帖子', 10, true, '发布帖子', 5, 'FORUM_POST', 'DAILY');
INSERT INTO growth.task_rule (id, daily_limit, description, exp_reward, is_active, name, points_reward, task_code, type) VALUES (2, 20, '在社区讨论回复他人帖子', 2, true, '回复帖子', 1, 'FORUM_REPLY', 'DAILY');
INSERT INTO growth.task_rule (id, daily_limit, description, exp_reward, is_active, name, points_reward, task_code, type) VALUES (3, 10, '你的帖子获得他人加分', 3, true, '帖子被加分', 2, 'FORUM_TOPIC_SCORED', 'DAILY');
INSERT INTO growth.task_rule (id, daily_limit, description, exp_reward, is_active, name, points_reward, task_code, type) VALUES (4, 3, '你的帖子被版主设为精华', 30, true, '帖子被加精', 20, 'FORUM_TOPIC_FEATURED', 'DAILY');


--
-- Data for Name: content_access_pass_plan; Type: TABLE DATA; Schema: identity; Owner: -
--

INSERT INTO identity.content_access_pass_plan (id, name, description, max_rating, duration_days, price_points, price_amount, listed, sort_order, created_at, updated_at, version) VALUES (1, '高级通行证', '开放 ADULT 作品访问权限，有效期30天。', 'ADULT', 30, 620, NULL, true, 0, '2027-01-02 20:07:01.621559+00', '2027-01-02 20:07:01.621559+00', 0);
INSERT INTO identity.content_access_pass_plan (id, name, description, max_rating, duration_days, price_points, price_amount, listed, sort_order, created_at, updated_at, version) VALUES (2, '临时高级通行证', '开放 ADULT 作品访问权限，有效期15天。', 'ADULT', 15, 256, NULL, true, 1, '2027-01-02 20:07:01.621559+00', '2027-01-02 20:07:01.621559+00', 0);


--
-- Data for Name: cache_revision; Type: TABLE DATA; Schema: system; Owner: -
--

INSERT INTO system.cache_revision (cache_name, revision) VALUES ('content-article', 92);
INSERT INTO system.cache_revision (cache_name, revision) VALUES ('content-feed', 92);
INSERT INTO system.cache_revision (cache_name, revision) VALUES ('system-config', 5);


--
-- Data for Name: installation_state; Type: TABLE DATA; Schema: system; Owner: -
--

INSERT INTO system.installation_state (id, initialized_at, initialized_by) VALUES (true, NULL, NULL);


--
-- Data for Name: storage_location; Type: TABLE DATA; Schema: system; Owner: -
--

INSERT INTO system.storage_location (id, location_code, provider_kind, created_at, display_name, enabled, default_upload, delivery_mode, delivery_base_url, settings_json, encrypted_secrets, updated_at, binding_locked_at) VALUES (1, 'local', 'local', '2027-01-02 20:06:59.288198+00', '本地私有存储', true, true, 'application-stream', '', '{"root":"./uploads/content-private"}', '', '2027-01-02 20:06:59.288198+00', NULL);


--
-- Name: document_category_id_seq; Type: SEQUENCE SET; Schema: content; Owner: -
--

SELECT pg_catalog.setval('content.document_category_id_seq', 6, true);


--
-- Name: taxonomy_term_id_seq; Type: SEQUENCE SET; Schema: content; Owner: -
--

SELECT pg_catalog.setval('content.taxonomy_term_id_seq', 28, true);


--
-- Name: board_category_id_seq; Type: SEQUENCE SET; Schema: forum; Owner: -
--

SELECT pg_catalog.setval('forum.board_category_id_seq', 4, true);


--
-- Name: board_id_seq; Type: SEQUENCE SET; Schema: forum; Owner: -
--

SELECT pg_catalog.setval('forum.board_id_seq', 9, true);


--
-- Name: sys_level_rule_id_seq1; Type: SEQUENCE SET; Schema: growth; Owner: -
--

SELECT pg_catalog.setval('growth.sys_level_rule_id_seq1', 5, true);


--
-- Name: sys_signin_config_id_seq1; Type: SEQUENCE SET; Schema: growth; Owner: -
--

SELECT pg_catalog.setval('growth.sys_signin_config_id_seq1', 7, true);


--
-- Name: sys_task_rule_id_seq1; Type: SEQUENCE SET; Schema: growth; Owner: -
--

SELECT pg_catalog.setval('growth.sys_task_rule_id_seq1', 4, true);


--
-- Name: content_access_pass_plan_id_seq; Type: SEQUENCE SET; Schema: identity; Owner: -
--

SELECT pg_catalog.setval('identity.content_access_pass_plan_id_seq', 2, true);


--
-- Name: storage_location_id_seq; Type: SEQUENCE SET; Schema: system; Owner: -
--

SELECT pg_catalog.setval('system.storage_location_id_seq', 2, true);


--
-- PostgreSQL database dump complete
--


