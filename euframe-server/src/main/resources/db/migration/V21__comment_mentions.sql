-- 文章评论的 @ 提及。
--
-- 论坛回复是富文本，提及能从正文的 span[data-mention] 里解析出来；
-- 文章评论正文是纯文本（interaction.comment.content_text），没有可解析的结构，
-- 因此由客户端在提交时显式带上被 @ 的用户 id，服务端校验后落这一列。
--
-- 用数组列而不是关联表：单条评论最多 10 个提及（与论坛 ForumMentionParser.MAX_MENTIONS 对齐），
-- 且没有"按被提及人反查评论"的读场景——那个诉求由 message.notification 承担。
ALTER TABLE interaction.comment
    ADD COLUMN mention_user_ids bigint[] DEFAULT '{}'::bigint[] NOT NULL;

ALTER TABLE interaction.comment
    ADD CONSTRAINT ck_comment_mentions
    CHECK (cardinality(mention_user_ids) <= 10);

COMMENT ON COLUMN interaction.comment.mention_user_ids IS
    '被 @ 的用户 id（有序、去重、不含评论作者本人）。正文里对应的 "@昵称" 由前端按此列高亮。';
