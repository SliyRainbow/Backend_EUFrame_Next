-- ============================================================================
-- V82：评论管理——审核员删除违规的作品评论，记下是谁、什么时候、为什么删的
-- ============================================================================
-- 评论原先没有删除入口（V33 的注释里留了「将来加删除接口时，记得同事务递减 comment_count」）。
-- 删除是软删除：status 置 DELETED，读者看不到；作品的评论数只数可见评论，由删除语句在同一事务递减。
-- 删根评论时它下面的回复一起删（两层结构，回复的 parent_id 都指向根评论）。
--
-- 删除信息只允许出现在已删除的评论上；老数据里那一条迁移带进来的 DELETED 评论没有删除信息，照样合法。
-- 删除人账号被删时置空，删除记录（时间、原因）仍在。

ALTER TABLE interaction.comment
    ADD COLUMN deleted_by bigint,
    ADD COLUMN deleted_at timestamp with time zone,
    ADD COLUMN delete_reason character varying(500),
    ADD CONSTRAINT fk_interaction_comment_deleted_by
        FOREIGN KEY (deleted_by) REFERENCES identity.user_account(id) ON DELETE SET NULL,
    ADD CONSTRAINT ck_comment_deletion
        CHECK (status = 'DELETED' OR (deleted_by IS NULL AND deleted_at IS NULL AND delete_reason IS NULL));

COMMENT ON COLUMN interaction.comment.deleted_by IS '删除这条评论的审核员；删根评论时它下面的回复记同一人';
COMMENT ON COLUMN interaction.comment.delete_reason IS '写给评论作者的删除原因，随站内通知发出';

-- 外键列要有以它开头的索引；只有被删的评论才有值
CREATE INDEX idx_comment_deleted_by ON interaction.comment (deleted_by) WHERE deleted_by IS NOT NULL;

-- 后台评论管理按时间倒序翻看全站评论（按作品、按用户的两条索引只覆盖可见评论）
CREATE INDEX idx_comment_latest ON interaction.comment (created_at DESC, id DESC);
