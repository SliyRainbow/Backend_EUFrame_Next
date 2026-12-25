-- V163: 为作品分类（content.taxonomy_term）补充可选图标字段，与论坛版块统一支持可视化图标配置
ALTER TABLE content.taxonomy_term
    ADD COLUMN icon varchar(128);

ALTER TABLE content.taxonomy_term
    ADD CONSTRAINT ck_content_taxonomy_term_icon
        CHECK (icon IS NULL OR icon ~ '^i-[a-z0-9-]+$');
