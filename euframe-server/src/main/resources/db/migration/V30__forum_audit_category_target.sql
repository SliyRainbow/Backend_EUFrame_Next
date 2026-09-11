-- 论坛审计流水要能记录「版块分类」这一类目标。
--
-- V13 建表时 target_type 是 varchar(8) 且 CHECK 只允许 TOPIC/REPLY/BOARD，
-- 于是 V28 引入的分类增删改一写审计就撞约束（PSQLException → 409），
-- 分类本身其实已经插进去了，只是同事务回滚——管理端看到的是"创建失败"。
--
-- 一并把长度放宽到 16：8 个字符连 CATEGORY 都刚好顶满，再加一类就又要改表。
ALTER TABLE forum.moderation_event
    ALTER COLUMN target_type TYPE varchar(16);

ALTER TABLE forum.moderation_event
    DROP CONSTRAINT ck_forum_moderation_target;

ALTER TABLE forum.moderation_event
    ADD CONSTRAINT ck_forum_moderation_target
        CHECK (target_type IN ('TOPIC', 'REPLY', 'BOARD', 'CATEGORY'));

COMMENT ON COLUMN forum.moderation_event.target_type IS
    '处置目标类型：TOPIC 帖子 / REPLY 回复 / BOARD 版块 / CATEGORY 版块分类';
