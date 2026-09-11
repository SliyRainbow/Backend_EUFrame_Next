-- 版主制度。
--
-- 老站（子比）的版主是**按版块授权**的：管某个版块的人可以审/删/移动/置顶/加精该版块下的帖子，
-- 但不具备全站权限。老库里确实在用（9 个版块中 3 个有版主，共 6 条任命）。
-- 我们此前只有全局 EDITOR/管理员，缺这一层，所以社区自治全靠管理员一个人扛。
--
-- 授权范围刻意收窄（与子比相比）：
--   版主能做  —— 本版块帖子的 审核 / 隐藏 / 恢复 / 删除 / 版内置顶 / 加精 / 锁定，删除本版块回复
--   版主不能做 —— 全站置顶、建/改版块、任命其他版主、禁言用户
-- 理由：这些动作影响面超出单个版块，出问题不好收拾；先给最常用的日常治理权限。
CREATE TABLE forum.board_moderator (
    board_id bigint NOT NULL,
    user_id bigint NOT NULL,
    granted_by bigint NOT NULL,
    granted_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (board_id, user_id),
    CONSTRAINT fk_board_moderator_board FOREIGN KEY (board_id)
        REFERENCES forum.board (id) ON DELETE CASCADE
);

-- 判权在每次管理动作上都要查一次（按 user 反查他管哪些版块，也按 (board,user) 点查）
CREATE INDEX idx_board_moderator_user ON forum.board_moderator (user_id);

COMMENT ON TABLE forum.board_moderator IS
    '版块版主。授权范围见 V23 迁移注释：仅限本版块的日常治理，不含全站动作。';
