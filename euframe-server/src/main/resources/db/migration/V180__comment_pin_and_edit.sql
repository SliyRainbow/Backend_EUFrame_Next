-- 作品评论置顶与编辑时间戳，以及论坛回复编辑时间戳。
--
-- 1. interaction.comment 增加 pinned / pinned_at / edited_at，并用部分唯一索引保证每篇作品最多一条置顶根评论。
-- 2. forum.reply 增加 edited_at，用于前端展示“已编辑”标识。
ALTER TABLE interaction.comment
    ADD COLUMN pinned boolean DEFAULT false NOT NULL,
    ADD COLUMN pinned_at timestamp with time zone,
    ADD COLUMN edited_at timestamp with time zone;

ALTER TABLE interaction.comment
    ADD CONSTRAINT ck_comment_pin_root_only
        CHECK (NOT pinned OR parent_id IS NULL);

CREATE UNIQUE INDEX uk_comment_pinned_root_per_article
    ON interaction.comment (article_id)
    WHERE pinned = true AND parent_id IS NULL;

ALTER TABLE forum.reply
    ADD COLUMN edited_at timestamp with time zone;
