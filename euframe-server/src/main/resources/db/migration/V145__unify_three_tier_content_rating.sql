-- =============================================================================
-- V145: 统一全站内容分级为三档模型（GENERAL / TEEN / ADULT）
--
-- 背景与设计说明：
--   全站内容受众分级规范收敛为三档：
--   - GENERAL（全年龄，无需通行证）
--   - TEEN（青少年，无需通行证）
--   - ADULT（仅限成人，需持有效通行证或站务审核权限）
--   历史预留的第四档 MATURE（成人指导）从未投入线上生产使用，本迁移将潜在历史
--   数据幂等归并至 TEEN，并同步收紧内容主表与通行证域的 CHECK 约束。
-- =============================================================================

UPDATE content.article
SET content_rating = 'TEEN'
WHERE content_rating = 'MATURE';

UPDATE content.article_revision
SET content = jsonb_set(content, '{rating}', '"TEEN"'::jsonb)
WHERE content ->> 'rating' = 'MATURE';

UPDATE identity.content_access_pass
SET max_rating = 'TEEN'
WHERE max_rating = 'MATURE';

UPDATE identity.content_access_pass_plan
SET max_rating = 'TEEN'
WHERE max_rating = 'MATURE';

UPDATE identity.content_access_pass_purchase
SET max_rating = 'TEEN'
WHERE max_rating = 'MATURE';

ALTER TABLE content.article
    DROP CONSTRAINT IF EXISTS ck_article_rating,
    ADD CONSTRAINT ck_article_rating CHECK (content_rating IN ('GENERAL', 'TEEN', 'ADULT'));

ALTER TABLE identity.content_access_pass
    DROP CONSTRAINT IF EXISTS ck_content_access_pass_rating,
    ADD CONSTRAINT ck_content_access_pass_rating CHECK (max_rating IN ('TEEN', 'ADULT'));

ALTER TABLE identity.content_access_pass_plan
    DROP CONSTRAINT IF EXISTS ck_content_access_pass_plan_rating,
    ADD CONSTRAINT ck_content_access_pass_plan_rating CHECK (max_rating IN ('TEEN', 'ADULT'));

ALTER TABLE identity.content_access_pass_purchase
    DROP CONSTRAINT IF EXISTS ck_content_access_pass_purchase_rating,
    ADD CONSTRAINT ck_content_access_pass_purchase_rating CHECK (max_rating IN ('TEEN', 'ADULT'));
