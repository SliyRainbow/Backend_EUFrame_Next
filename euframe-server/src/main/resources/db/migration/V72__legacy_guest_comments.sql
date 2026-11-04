-- 老站游客评论：系统占位账号、游客署名、评论两层结构。
--
-- 老站（WordPress）迁移时，游客（user_id = 0）的 173 条评论挂在了一个新造的占位账号「历史访客」名下。
-- 当时账号状态只有正常 / 封禁两种，只能写成封禁来挡住登录；V71 起封禁账号的内容对别人屏蔽，
-- 这批游客评论跟着被当成了封禁用户的发言。游客各自填的昵称也在迁移时全部折叠成了「历史访客」。

-- 1. 账号状态多一个取值：2 = 系统占位（AccountStatus.SYSTEM）。不对应真人，不能登录（登录各处只认 1），
--    名下内容照常展示。把现有账号归进来由 db-export/seed/oldwp-guest-comment-attribution.sql 按用户名做：
--    那是这份库的迁移数据，不是每个环境都有，不写进版本化迁移。
ALTER TABLE identity.user_account DROP CONSTRAINT ck_tb_user_status;
ALTER TABLE identity.user_account
    ADD CONSTRAINT ck_user_account_status CHECK (status IN (0, 1, 2));
COMMENT ON COLUMN identity.user_account.status IS
    '0 = 封禁（不能登录，名下内容对别人屏蔽）；1 = 正常；2 = 系统占位（不对应真人，不能登录，名下内容照常展示）';

-- 2. 按状态的两个部分索引，各只收极少数几行，反连接查它们不随全站账号数增长：
--    被封禁的——status 不在 (1, 2)，谓词与 AccountStandingSql.inGoodStanding 一致
--    （将来新增、还没归类的状态也落在这里，内容默认屏蔽）；
--    系统占位的——谓词与 AccountStandingSql.isPerson 一致：推荐的协同过滤只数真人。
DROP INDEX identity.idx_user_account_inactive;
CREATE INDEX idx_user_account_banned ON identity.user_account (id) WHERE status NOT IN (1, 2);
CREATE INDEX idx_user_account_system ON identity.user_account (id) WHERE status = 2;

-- 3. 老站游客的署名，按评论记。游客不是账号，署名是那条评论自己的属性（他当时在表单里填的昵称），
--    所以记在评论这一侧、不去为每位游客造账号。两种行：游客写的评论（author_name），
--    以及回复游客的评论（reply_to_name：评论只记被回复者的账号，游客的账号都是那一个占位账号，
--    分不出回复的是哪位游客）。写入由上面那份 seed 脚本从老库导出里恢复；新评论必须登录，不会再写这张表。
CREATE TABLE interaction.legacy_guest_attribution (
    comment_id    bigint      NOT NULL,
    author_name   varchar(64),
    reply_to_name varchar(64),
    CONSTRAINT pk_legacy_guest_attribution PRIMARY KEY (comment_id),
    CONSTRAINT fk_legacy_guest_attribution_comment FOREIGN KEY (comment_id)
        REFERENCES interaction.comment (id) ON DELETE CASCADE,
    CONSTRAINT ck_legacy_guest_attribution_present CHECK (author_name IS NOT NULL OR reply_to_name IS NOT NULL),
    CONSTRAINT ck_legacy_guest_attribution_author_name
        CHECK (author_name IS NULL OR length(btrim(author_name)) > 0),
    CONSTRAINT ck_legacy_guest_attribution_reply_to_name
        CHECK (reply_to_name IS NULL OR length(btrim(reply_to_name)) > 0)
);
COMMENT ON TABLE interaction.legacy_guest_attribution IS
    '老站游客的署名：游客写的评论记 author_name，回复游客的评论记 reply_to_name。只有历史导入的数据有。';

-- 4. 作品评论只有两层：楼中楼都挂在主评论下（createComment 按主评论归线程，列表只取主评论的直接子评论）。
--    迁移时保留了原始回复链，更深的回复挂在了楼中楼下面，页面上永远显示不出来。把它们挂回所在的主评论；
--    reply_to_user_id 本来就是直接父评论的作者，「回复 某某」不受影响。
WITH RECURSIVE thread AS (
    SELECT id, id AS root_id FROM interaction.comment WHERE parent_id IS NULL
    UNION ALL
    SELECT child.id, thread.root_id
    FROM interaction.comment child
    JOIN thread ON child.parent_id = thread.id
)
UPDATE interaction.comment comment
SET parent_id = thread.root_id
FROM thread
WHERE thread.id = comment.id
  AND comment.parent_id IS NOT NULL
  AND comment.parent_id <> thread.root_id;

-- 守住两层结构：回复只能挂在同一作品的主评论下，有回复的主评论也不能再挂到别处。
-- 应用层本来就这么写；守在库里，是为了批量导入、手工修数据这类绕过应用的写入不再悄悄藏掉评论。
CREATE FUNCTION interaction.enforce_two_level_comment_thread() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.parent_id IS NULL THEN
        RETURN NEW;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM interaction.comment parent
        WHERE parent.id = NEW.parent_id AND parent.parent_id IS NULL AND parent.article_id = NEW.article_id
    ) THEN
        RAISE EXCEPTION 'comment % must reply to a top-level comment of article %', NEW.id, NEW.article_id
            USING ERRCODE = 'check_violation';
    END IF;
    IF TG_OP = 'UPDATE' AND EXISTS (SELECT 1 FROM interaction.comment child WHERE child.parent_id = NEW.id) THEN
        RAISE EXCEPTION 'comment % has replies and must stay top-level', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER trg_comment_two_level_thread
BEFORE INSERT OR UPDATE OF parent_id, article_id ON interaction.comment
FOR EACH ROW EXECUTE FUNCTION interaction.enforce_two_level_comment_thread();
