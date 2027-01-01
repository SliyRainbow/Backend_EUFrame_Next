-- V184: 商城公开货架商品指标汇总投影表与副标题三元组索引。
--
-- 解决 storefront 按销量（sales_desc）与评分（rating_desc）分页排序时对
-- commerce.order_line / commerce.shop_order / commerce.product_favorite /
-- commerce.product_evaluation 逐商品执行 LEFT JOIN LATERAL 全历史聚合的问题：
-- 1) 独立建表 commerce.product_storefront_metrics，避免写入指标触发 commerce.product 的
--    @Version 乐观锁冲突；
-- 2) 由同步触发器在同事务内维护 sold_qty / favorite_count / visible_review_count /
--    visible_score_sum / avg_score，多商品更新按 product_id 升序加锁防死锁；
-- 3) 补齐 commerce.product(lower(subtitle)) 的 pg_trgm GIN 索引，与标题索引对称。

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE IF NOT EXISTS commerce.product_storefront_metrics (
    product_id           bigint NOT NULL,
    sold_qty             bigint NOT NULL DEFAULT 0,
    favorite_count       bigint NOT NULL DEFAULT 0,
    visible_review_count bigint NOT NULL DEFAULT 0,
    visible_score_sum    bigint NOT NULL DEFAULT 0,
    avg_score            numeric,
    updated_at           timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_product_storefront_metrics PRIMARY KEY (product_id),
    CONSTRAINT fk_product_storefront_metrics_product FOREIGN KEY (product_id)
        REFERENCES commerce.product (id) ON DELETE CASCADE,
    CONSTRAINT ck_product_storefront_metrics_sold_qty CHECK (sold_qty >= 0),
    CONSTRAINT ck_product_storefront_metrics_favorite_count CHECK (favorite_count >= 0),
    CONSTRAINT ck_product_storefront_metrics_visible_review_count CHECK (visible_review_count >= 0),
    CONSTRAINT ck_product_storefront_metrics_visible_score_sum CHECK (visible_score_sum >= 0),
    CONSTRAINT ck_product_storefront_metrics_avg_score CHECK (
        (visible_review_count = 0 AND visible_score_sum = 0 AND avg_score IS NULL)
        OR (visible_review_count > 0 AND avg_score IS NOT NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_product_storefront_metrics_sales
    ON commerce.product_storefront_metrics (sold_qty DESC, favorite_count DESC, product_id DESC);

CREATE INDEX IF NOT EXISTS idx_product_storefront_metrics_rating
    ON commerce.product_storefront_metrics (avg_score DESC NULLS LAST, visible_review_count DESC, product_id DESC);

CREATE INDEX IF NOT EXISTS idx_product_subtitle_lower_trgm
    ON commerce.product USING gin (lower(subtitle::text) public.gin_trgm_ops);

COMMENT ON TABLE commerce.product_storefront_metrics IS
    '商品货架排序指标投影表：同步维护成交销量、收藏数与公开评价统计，避免列表分页扫描全量历史交易与评价表。';

-- 回填既有商品的货架指标（按 product_id 升序写入）。
INSERT INTO commerce.product_storefront_metrics (
    product_id,
    sold_qty,
    favorite_count,
    visible_review_count,
    visible_score_sum,
    avg_score,
    updated_at
)
SELECT
    p.id AS product_id,
    COALESCE(sales.sold_qty, 0) AS sold_qty,
    COALESCE(fav.favorite_count, 0) AS favorite_count,
    COALESCE(eval.visible_review_count, 0) AS visible_review_count,
    COALESCE(eval.visible_score_sum, 0) AS visible_score_sum,
    CASE
        WHEN COALESCE(eval.visible_review_count, 0) > 0
            THEN eval.visible_score_sum::numeric / eval.visible_review_count
        ELSE NULL
    END AS avg_score,
    CURRENT_TIMESTAMP AS updated_at
FROM commerce.product p
LEFT JOIN (
    SELECT ol.product_id, SUM(ol.quantity)::bigint AS sold_qty
    FROM commerce.order_line ol
    JOIN commerce.shop_order o ON o.id = ol.order_id
    WHERE ol.product_id IS NOT NULL
      AND o.status IN ('PAID', 'SHIPPED', 'FULFILLED')
    GROUP BY ol.product_id
) sales ON sales.product_id = p.id
LEFT JOIN (
    SELECT f.product_id, COUNT(*)::bigint AS favorite_count
    FROM commerce.product_favorite f
    GROUP BY f.product_id
) fav ON fav.product_id = p.id
LEFT JOIN (
    SELECT e.product_id,
           COUNT(*)::bigint AS visible_review_count,
           SUM(e.score)::bigint AS visible_score_sum
    FROM commerce.product_evaluation e
    WHERE e.hidden_at IS NULL
    GROUP BY e.product_id
) eval ON eval.product_id = p.id
ORDER BY p.id
ON CONFLICT (product_id) DO UPDATE SET
    sold_qty = EXCLUDED.sold_qty,
    favorite_count = EXCLUDED.favorite_count,
    visible_review_count = EXCLUDED.visible_review_count,
    visible_score_sum = EXCLUDED.visible_score_sum,
    avg_score = EXCLUDED.avg_score,
    updated_at = EXCLUDED.updated_at;

-- 增量更新单个商品的指标投影行；纯扣减走 UPDATE 以安全兼容级联删除商品。
CREATE OR REPLACE FUNCTION commerce.apply_product_storefront_metrics_delta(
    p_product_id bigint,
    p_sold_delta bigint,
    p_favorite_delta bigint,
    p_review_count_delta bigint,
    p_score_sum_delta bigint
)
    RETURNS void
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

-- 订单状态进入或离开已计入销量状态（PAID / SHIPPED / FULFILLED）时，按 product_id 升序更新销量。
CREATE OR REPLACE FUNCTION commerce.trg_sync_metrics_on_shop_order()
    RETURNS trigger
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

DROP TRIGGER IF EXISTS trg_shop_order_sync_product_metrics ON commerce.shop_order;
CREATE TRIGGER trg_shop_order_sync_product_metrics
    AFTER INSERT OR UPDATE ON commerce.shop_order
    FOR EACH ROW
    EXECUTE FUNCTION commerce.trg_sync_metrics_on_shop_order();

DROP TRIGGER IF EXISTS trg_shop_order_delete_sync_product_metrics ON commerce.shop_order;
CREATE TRIGGER trg_shop_order_delete_sync_product_metrics
    BEFORE DELETE ON commerce.shop_order
    FOR EACH ROW
    EXECUTE FUNCTION commerce.trg_sync_metrics_on_shop_order();

-- 订单行增删改时同步销量（忽略 product_id 为 NULL 的历史快照行）。
CREATE OR REPLACE FUNCTION commerce.trg_sync_metrics_on_order_line()
    RETURNS trigger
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

DROP TRIGGER IF EXISTS trg_order_line_sync_product_metrics ON commerce.order_line;
CREATE TRIGGER trg_order_line_sync_product_metrics
    AFTER INSERT OR UPDATE OR DELETE ON commerce.order_line
    FOR EACH ROW
    EXECUTE FUNCTION commerce.trg_sync_metrics_on_order_line();

-- 收藏增删改时同步 favorite_count。
CREATE OR REPLACE FUNCTION commerce.trg_sync_metrics_on_product_favorite()
    RETURNS trigger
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

DROP TRIGGER IF EXISTS trg_product_favorite_sync_product_metrics ON commerce.product_favorite;
CREATE TRIGGER trg_product_favorite_sync_product_metrics
    AFTER INSERT OR UPDATE OR DELETE ON commerce.product_favorite
    FOR EACH ROW
    EXECUTE FUNCTION commerce.trg_sync_metrics_on_product_favorite();

-- 评价增删或 hidden_at / score 变更时同步公开评价数、总分与均分。
CREATE OR REPLACE FUNCTION commerce.trg_sync_metrics_on_product_evaluation()
    RETURNS trigger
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

DROP TRIGGER IF EXISTS trg_product_evaluation_sync_product_metrics ON commerce.product_evaluation;
CREATE TRIGGER trg_product_evaluation_sync_product_metrics
    AFTER INSERT OR UPDATE OR DELETE ON commerce.product_evaluation
    FOR EACH ROW
    EXECUTE FUNCTION commerce.trg_sync_metrics_on_product_evaluation();
