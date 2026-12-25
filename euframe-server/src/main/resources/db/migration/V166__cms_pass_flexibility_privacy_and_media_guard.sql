-- =============================================================================
-- V166: 通行证套餐全年龄与弹性时长解耦、私信陌生人/拉黑治理及文档媒体误删守卫补齐
-- =============================================================================

-- 1. 解耦内容通行证套餐硬编码（允许 TEEN 全年龄会员通行证与 ADULT 成人通行证，支持永久或 1–3650 天自定义时长）
ALTER TABLE identity.content_access_pass_plan
    DROP CONSTRAINT IF EXISTS ck_content_access_pass_plan_catalogue;

DROP INDEX IF EXISTS identity.uk_content_access_pass_plan_listed_duration;

ALTER TABLE identity.content_access_pass_plan
    ADD CONSTRAINT ck_content_access_pass_plan_catalogue
    CHECK (
        NOT listed OR (
            max_rating IN ('TEEN', 'ADULT')
            AND (duration_days IS NULL OR (duration_days >= 1 AND duration_days <= 3650))
        )
    );

CREATE UNIQUE INDEX IF NOT EXISTS uk_content_access_pass_plan_listed_tier_duration
    ON identity.content_access_pass_plan (max_rating, COALESCE(duration_days, 0))
    WHERE listed;

COMMENT ON TABLE identity.content_access_pass_plan IS
    '内容与会员通行证套餐目录：支持 TEEN（全年龄会员权益）与 ADULT（成人分级及会员权益），时长支持永久或 1–3650 天。';

-- 2. 用户私信接收范围策略与黑名单关系表
ALTER TABLE identity.user_privacy_settings
    ADD COLUMN IF NOT EXISTS direct_message_policy varchar(16) NOT NULL DEFAULT 'ALL'
        CONSTRAINT ck_user_privacy_dm_policy
        CHECK (direct_message_policy IN ('ALL', 'FOLLOWING_ONLY', 'MUTUAL_FOLLOW', 'NONE'));

COMMENT ON COLUMN identity.user_privacy_settings.direct_message_policy IS
    '私信接收范围策略：ALL（所有人）、FOLLOWING_ONLY（我关注的人或已有会话）、MUTUAL_FOLLOW（互相关注好友）、NONE（仅站务通知）。';

CREATE TABLE IF NOT EXISTS identity.user_block (
    blocker_id bigint NOT NULL REFERENCES identity.user_account(id) ON DELETE CASCADE,
    blocked_id bigint NOT NULL REFERENCES identity.user_account(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT ck_user_block_not_self CHECK (blocker_id <> blocked_id)
);

CREATE INDEX IF NOT EXISTS idx_user_block_blocked ON identity.user_block (blocked_id);

COMMENT ON TABLE identity.user_block IS '用户拉黑关系表：任意一方拉黑后阻断双向私信骚扰。';

-- 3. 补齐媒体资产软删除保护触发器对帮助文档正文图片（content.document_image）的引用检查
CREATE OR REPLACE FUNCTION content.guard_media_asset_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'DELETED' AND OLD.status <> 'DELETED' AND (
        EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.document_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_description_image WHERE asset_id = OLD.id)
        OR EXISTS (SELECT 1 FROM commerce.product_media_asset WHERE asset_id = OLD.id)
    ) THEN
        RAISE EXCEPTION 'Referenced files cannot be deleted' USING ERRCODE = '23514', CONSTRAINT = 'ck_media_asset_not_in_use';
    END IF;
    RETURN NEW;
END;
$$;
