-- V162: forum subject/tag backoffice governance, pinned official subjects, and audit target constraint.
--
-- Design notes:
-- 1. Only cross-board subjects (kind = 'TOPIC') may be pinned as official/recommended subjects;
--    ck_forum_tag_pinned_kind enforces (NOT pinned OR kind = 'TOPIC') at the database constraint level.
-- 2. idx_forum_tag_admin_list supports O(page_size) backoffice pagination across TOPIC / TAG / UNUSED views,
--    while idx_forum_tag_name_trgm extends trigram ILIKE search from TOPIC-only to both TOPIC and TAG.
-- 3. Expands forum.moderation_event.ck_forum_moderation_target to record TAG governance audit trails
--    (CREATE / RENAME / PIN / UNPIN / MERGE / DELETE / PURGE_UNUSED) atomically in the same transaction.

ALTER TABLE forum.tag
    ADD COLUMN pinned boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT ck_forum_tag_pinned_kind CHECK (NOT pinned OR kind = 'TOPIC');

COMMENT ON COLUMN forum.tag.pinned IS '官方置顶推荐标记（仅 kind = TOPIC 允许为 true；开启后即使 0 帖也可在话题榜与发帖选择器顶部冷启动露出）';

DROP INDEX IF EXISTS forum.idx_forum_subject_name_search;

CREATE INDEX idx_forum_tag_name_trgm
    ON forum.tag USING gin (name public.gin_trgm_ops);

CREATE INDEX idx_forum_tag_admin_list
    ON forum.tag (kind, pinned DESC, usage_count DESC, id DESC);

ALTER TABLE forum.moderation_event
    DROP CONSTRAINT ck_forum_moderation_target,
    ADD CONSTRAINT ck_forum_moderation_target
        CHECK (target_type IN ('TOPIC', 'REPLY', 'BOARD', 'CATEGORY', 'TAG'));

COMMENT ON COLUMN forum.moderation_event.target_type IS '处置目标类型：TOPIC 帖子 / REPLY 回复 / BOARD 版块 / CATEGORY 版块分类 / TAG 话题与标签';
