-- V94: 主题改由用户自己做，只给自己看。
--
-- 1) 装扮不再有「主题」这一种：系统商城只卖头像框与头衔（都是别人看得见的外观）。
--    V92 刚建，开发库里还没有任何装扮；若哪个库已经上架过主题装扮，这里报错停下，由人决定怎么处理那些购买记录。
-- 2) 删掉 V4 从老站搬来的 system.theme（老的「主题市场」）。前端从没接过它，开发库里一行也没有；
--    它的 token 是「任意变量名 → 任意值」，原样拼进样式表就是注入口子，新主题不沿用这份数据与格式。
-- 3) theme.user_theme：每人至多一份自己的主题（主键 user_id），停用时设置留着。
--    整份设置是一个 jsonb 文档（配色、圆角、字体、界面大小、背景、侧栏、顶栏、首页），读写都是整份，
--    从不按文档里的字段查询，所以不拆成列；schema_version 记录文档按哪一版格式写的，读的一方按版本解释。
--    文档里的每个值由应用层按白名单校验（颜色只认 #rrggbb、图片只认本站上传的地址、文字只当文字、
--    快捷入口只认站内路径），表上只兜住「是个对象、不超过 16 KB」。

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM decoration.catalog_item WHERE kind = 'THEME') THEN
        RAISE EXCEPTION 'decoration.catalog_item still lists THEME decorations; settle them before V94';
    END IF;
END $$;

ALTER TABLE decoration.catalog_item DROP CONSTRAINT ck_catalog_item_kind;
ALTER TABLE decoration.catalog_item
    ADD CONSTRAINT ck_catalog_item_kind CHECK (kind IN ('AVATAR_FRAME', 'USER_TITLE'));
ALTER TABLE decoration.catalog_item DROP CONSTRAINT ck_catalog_item_look;
ALTER TABLE decoration.catalog_item ADD CONSTRAINT ck_catalog_item_look CHECK (
    (kind = 'AVATAR_FRAME' AND image_url IS NOT NULL AND title_text IS NULL AND color IS NULL)
    OR (kind = 'USER_TITLE' AND image_url IS NULL AND title_text IS NOT NULL AND color IS NOT NULL));
COMMENT ON TABLE decoration.catalog_item IS
    'Decorations sold by the platform: avatar frames and user titles. Kind is immutable once created.';

DROP TABLE system.theme;

CREATE SCHEMA IF NOT EXISTS theme;

CREATE TABLE theme.user_theme (
    user_id bigint PRIMARY KEY,
    -- 停用时整站回到站点默认的样子，设置留着
    enabled boolean NOT NULL DEFAULT true,
    schema_version smallint NOT NULL,
    settings jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_user_theme_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT ck_user_theme_schema_version CHECK (schema_version >= 1),
    CONSTRAINT ck_user_theme_settings CHECK (
        jsonb_typeof(settings) = 'object' AND octet_length(settings::text) <= 16384)
);
COMMENT ON TABLE theme.user_theme IS
    'Each user''s own site theme (looks and layout), shown to that user only. One row per user; settings is a versioned document.';
