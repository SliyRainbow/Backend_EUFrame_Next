-- V190: 在 commerce.product_storefront_metrics 预计算在售规格最低现金价与最低积分价。
--
-- 解决 storefront 按价格排序（price_asc / price_desc，现金与积分两套口径）时在 ORDER BY 中对
-- commerce.product_sku 执行逐行相关子查询 (SELECT MIN(...)) 的问题：
-- 1) 在 commerce.product_storefront_metrics 扩展 min_cash_price / min_points_price 列并回填；
-- 2) 由 commerce.product_sku 同步触发器在同事务内维护两列，多商品变更按 product_id 升序刷新防死锁，
--    不触碰 commerce.product 行，避免干扰 @Version 乐观锁；
-- 3) 建立支持现金/积分升序与降序（NULLS LAST, product_id ASC）的 B-tree 索引。

ALTER TABLE commerce.product_storefront_metrics
    ADD COLUMN IF NOT EXISTS min_cash_price numeric(19,2),
    ADD COLUMN IF NOT EXISTS min_points_price bigint;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'ck_product_storefront_metrics_min_cash_price'
          AND conrelid = 'commerce.product_storefront_metrics'::regclass
    ) THEN
        ALTER TABLE commerce.product_storefront_metrics
            ADD CONSTRAINT ck_product_storefront_metrics_min_cash_price
                CHECK (min_cash_price IS NULL OR min_cash_price > 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'ck_product_storefront_metrics_min_points_price'
          AND conrelid = 'commerce.product_storefront_metrics'::regclass
    ) THEN
        ALTER TABLE commerce.product_storefront_metrics
            ADD CONSTRAINT ck_product_storefront_metrics_min_points_price
                CHECK (min_points_price IS NULL OR min_points_price > 0);
    END IF;
END;
$$;

CREATE INDEX IF NOT EXISTS idx_product_storefront_metrics_min_cash_price_asc
    ON commerce.product_storefront_metrics (min_cash_price ASC NULLS LAST, product_id ASC);

CREATE INDEX IF NOT EXISTS idx_product_storefront_metrics_min_cash_price_desc
    ON commerce.product_storefront_metrics (min_cash_price DESC NULLS LAST, product_id ASC);

CREATE INDEX IF NOT EXISTS idx_product_storefront_metrics_min_points_price_asc
    ON commerce.product_storefront_metrics (min_points_price ASC NULLS LAST, product_id ASC);

CREATE INDEX IF NOT EXISTS idx_product_storefront_metrics_min_points_price_desc
    ON commerce.product_storefront_metrics (min_points_price DESC NULLS LAST, product_id ASC);

COMMENT ON COLUMN commerce.product_storefront_metrics.min_cash_price IS
    '在售规格（is_active = true）的最低现金价；无在售现金规格时为 NULL。';

COMMENT ON COLUMN commerce.product_storefront_metrics.min_points_price IS
    '在售规格（is_active = true）的最低积分价；无在售积分规格时为 NULL。';

-- 回填既有商品的在售最低现金价与最低积分价（按 product_id 升序写入）。
INSERT INTO commerce.product_storefront_metrics (
    product_id,
    min_cash_price,
    min_points_price,
    updated_at
)
SELECT
    p.id AS product_id,
    sku_min.min_cash_price,
    sku_min.min_points_price,
    CURRENT_TIMESTAMP AS updated_at
FROM commerce.product p
LEFT JOIN (
    SELECT s.product_id,
           MIN(s.price_amount) AS min_cash_price,
           MIN(s.price_points) AS min_points_price
    FROM commerce.product_sku s
    WHERE s.is_active = true
    GROUP BY s.product_id
) sku_min ON sku_min.product_id = p.id
ORDER BY p.id
ON CONFLICT (product_id) DO UPDATE SET
    min_cash_price = EXCLUDED.min_cash_price,
    min_points_price = EXCLUDED.min_points_price,
    updated_at = EXCLUDED.updated_at;

-- 重算单个商品的在售最低现金价与最低积分价；商品被级联删除时跳过插入避免外键冲突。
CREATE OR REPLACE FUNCTION commerce.refresh_product_storefront_price_metrics(p_product_id bigint)
    RETURNS void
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

-- 规格增删改时同步对应商品的最低现金价与最低积分价。
CREATE OR REPLACE FUNCTION commerce.trg_sync_metrics_on_product_sku()
    RETURNS trigger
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

DROP TRIGGER IF EXISTS trg_product_sku_sync_product_metrics ON commerce.product_sku;
CREATE TRIGGER trg_product_sku_sync_product_metrics
    AFTER INSERT OR UPDATE OR DELETE ON commerce.product_sku
    FOR EACH ROW
    EXECUTE FUNCTION commerce.trg_sync_metrics_on_product_sku();
