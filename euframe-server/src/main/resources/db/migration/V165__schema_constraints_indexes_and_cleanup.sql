-- V165: 数据库级联约束修复、全文检索脏队列触发器锁竞争优化、分类树行级锁加固、
--       高频业务索引补齐、历史多章小说归并尾部清理及无用列收敛。

-- =====================================================================
-- 1. 认证会话轮换链级联删除修复（防止删除已发生令牌轮换的 OAuth 应用时触发 ck_auth_session_rotation 冲突）
-- =====================================================================
ALTER TABLE identity.auth_session
    DROP CONSTRAINT fk_auth_session_replaced_by,
    ADD CONSTRAINT fk_auth_session_replaced_by
        FOREIGN KEY (replaced_by_id) REFERENCES identity.auth_session (id) ON DELETE CASCADE;

-- =====================================================================
-- 2. 全文检索脏队列（CDC Outbox）触发器锁竞争与写入扇出优化
-- =====================================================================
-- 2.1 新建普通标签不涉及同义词组，仅当已参与 content.tag_alias 的标签改名或删除时才刷新 ('SYNONYMS', 0)，
--     消除高频打标场景对单行 ('SYNONYMS', 0) 的全局串行行锁争用。
DROP TRIGGER IF EXISTS trg_content_tag_synonyms_dirty ON content.tag;
DROP FUNCTION IF EXISTS system.trg_mark_tag_synonyms_dirty_stmt();

CREATE OR REPLACE FUNCTION system.trg_mark_aliased_tag_synonyms_dirty()
    RETURNS trigger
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

CREATE TRIGGER trg_content_tag_synonyms_dirty
    AFTER DELETE OR UPDATE OF name, normalized_name
    ON content.tag
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_aliased_tag_synonyms_dirty();

-- 2.2 作者资料/状态变更与论坛版块变更仅向已发布记录（或曾进入公开检索范围的记录）扇出，避免草稿与软删归档记录空跑入队
CREATE OR REPLACE FUNCTION system.trg_mark_author_search_dirty()
    RETURNS trigger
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

CREATE OR REPLACE FUNCTION system.trg_mark_forum_board_search_dirty()
    RETURNS trigger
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

-- =====================================================================
-- 3. 二级分类树层级约束触发器并发锁加固（READ COMMITTED 下防并发挂载形成三级链）
-- =====================================================================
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

-- =====================================================================
-- 4. 补齐治理域操作人外键约束与高频查询复合/部分/三元组索引
-- =====================================================================
UPDATE moderation.report r
SET handled_by = NULL
WHERE handled_by IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM identity.user_account u WHERE u.id = r.handled_by);

UPDATE moderation.user_sanction s
SET revoked_by = NULL
WHERE revoked_by IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM identity.user_account u WHERE u.id = s.revoked_by);

CREATE INDEX idx_moderation_report_handled_by
    ON moderation.report (handled_by)
    WHERE handled_by IS NOT NULL;

ALTER TABLE moderation.report
    ADD CONSTRAINT fk_report_handled_by
        FOREIGN KEY (handled_by) REFERENCES identity.user_account (id) ON DELETE SET NULL;

CREATE INDEX idx_user_sanction_issued_by
    ON moderation.user_sanction (issued_by);

CREATE INDEX idx_user_sanction_revoked_by
    ON moderation.user_sanction (revoked_by)
    WHERE revoked_by IS NOT NULL;

ALTER TABLE moderation.user_sanction
    ADD CONSTRAINT fk_user_sanction_issued_by
        FOREIGN KEY (issued_by) REFERENCES identity.user_account (id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_user_sanction_revoked_by
        FOREIGN KEY (revoked_by) REFERENCES identity.user_account (id) ON DELETE SET NULL;

-- 商城订单：商户工作台全状态订单分页、已发货待自动确认扫描部分索引，并移除无查询命中的冗余买家时间索引
CREATE INDEX idx_shop_order_merchant_latest
    ON commerce.shop_order (merchant_id, id DESC);

CREATE INDEX idx_shop_order_shipped
    ON commerce.shop_order (id)
    WHERE status = 'SHIPPED';

DROP INDEX IF EXISTS commerce.idx_shop_order_buyer_created;

-- 商城商品与商品评价：补齐三元组模糊搜索 GIN 索引与已屏蔽评价后台筛选部分索引
CREATE INDEX idx_product_title_lower_trgm
    ON commerce.product USING gin (lower(title::text) public.gin_trgm_ops);

CREATE INDEX idx_product_evaluation_hidden_latest
    ON commerce.product_evaluation (created_at DESC, id DESC)
    WHERE hidden_at IS NOT NULL;

CREATE INDEX idx_product_evaluation_content_trgm
    ON commerce.product_evaluation USING gin (lower(content::text) public.gin_trgm_ops)
    WHERE content IS NOT NULL;

-- 推荐历史足迹：过期清理扫描索引
CREATE INDEX idx_view_history_last_viewed
    ON recommendation.view_history (last_viewed_at);

-- 作品分类关联外键索引补齐与后台巡检全局时间线冗余索引收敛：
-- 1) 覆盖 V160 新增复合外键 fk_article_taxonomy_term (term_id, article_type)，消除删除/更新分类词条时的全表扫描；
-- 2) 移除无分片前缀的 idx_article_admin_latest (created_at DESC, id DESC)，避免 PostgreSQL 在 ORDER BY ... LIMIT 场景下因物理堆积相关性错误抢占 idx_article_author_latest，后台全局列表统一走 idx_article_admin_type_latest 五路归并扫描。
CREATE INDEX idx_article_taxonomy_term_type
    ON content.article_taxonomy (term_id, article_type);

DROP INDEX IF EXISTS content.idx_article_admin_latest;

-- =====================================================================
-- 5. V164 历史多章小说归并一致性补正（对齐 V133 主评论可见性计数口径并清理已归档拆分稿的孤立章节媒体引用）
-- =====================================================================
DELETE FROM content.literature_chapter lc
USING content.article a
WHERE lc.article_id = a.id
  AND a.article_type = 'LITERATURE'
  AND a.deleted_at IS NOT NULL
  AND a.status = 'ARCHIVED'
  AND a.visibility = 'PRIVATE'
  AND (
      (a.author_id = 2428 AND a.title LIKE '地铁小马国：新曙光%' AND a.id <> 716)
      OR (a.author_id = 2456 AND a.title LIKE '【普通翻译组】辐射小马国：英雄%' AND a.id <> 727)
      OR (a.author_id = 2176 AND a.title LIKE '【长篇/翻译】机械甜贝儿%' AND a.id <> 784)
      OR (a.id = 818 AND a.author_id = 2724)
  );

UPDATE content.article_stat stat
SET comment_count = (
        SELECT COUNT(*)
        FROM interaction.comment visible
        WHERE visible.article_id = stat.article_id
          AND visible.status = 'VISIBLE'
          AND (
              visible.parent_id IS NULL
              OR EXISTS (
                  SELECT 1
                  FROM interaction.comment root
                  WHERE root.id = visible.parent_id
                    AND root.status = 'VISIBLE'
              )
          )
    ),
    updated_at = CURRENT_TIMESTAMP
WHERE stat.article_id IN (716, 727, 784, 817)
  AND EXISTS (
      SELECT 1
      FROM content.article a
      WHERE a.id = stat.article_id
        AND a.article_type = 'LITERATURE'
  );

-- =====================================================================
-- 6. 清理已由新表/新协议完全取代的历史冗余列
-- =====================================================================
-- 6.1 分区 Hero 精选操作审计统一由 content.hero_pick / hero_pick_channel 承载，移除 article 上不再读取的冗余编辑人/时间列
ALTER TABLE content.article
    DROP CONSTRAINT IF EXISTS article_editor_recommendation_by_fkey;

DROP INDEX IF EXISTS content.idx_article_editor_recommendation_by;

ALTER TABLE content.article
    DROP COLUMN IF EXISTS editor_recommendation_by,
    DROP COLUMN IF EXISTS editor_recommendation_at;

-- 6.2 易支付 V2 通道流水统一由 channel_trade_no 承载，移除从未读写的 gateway_payment_no
ALTER TABLE commerce.payment_attempt
    DROP COLUMN IF EXISTS gateway_payment_no;

-- 6.3 商户入驻审批时间统一由 commerce.merchant_application.reviewed_at 权威记录，移除重复冗余列 approved_at
ALTER TABLE commerce.merchant
    DROP COLUMN IF EXISTS approved_at;
