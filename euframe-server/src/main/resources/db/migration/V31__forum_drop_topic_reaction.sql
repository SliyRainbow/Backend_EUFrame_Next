-- 论坛帖子没有「点赞」这回事——老站（子比 BBS）的帖子只有顶/踩，也就是评分。
--
-- 核对过老库：260 篇 forum_post 里只有 1 篇挂着 like 元数据（值为 1，属噪声），
-- 而 post_type='post' 的文章有 4628 个赞——点赞是文章域的概念，被误挪到了论坛。
-- 我们库里 forum.topic_reaction 0 行、topic.reaction_count 全为 0，删除不丢数据。
--
-- 回复的点赞保留：老库 forum_post 的评论上有 1059 条 comment_like（合计 620 个赞），
-- 我们已迁入 forum.reply_reaction 578 行，且「精彩回复」正是按它挑的。
DROP TABLE IF EXISTS forum.topic_reaction;

-- 热度公式里的「点赞 × 3」一并去掉（见 JdbcForumTopicAdapter.HOT_SCORE_UPDATE），
-- 该项恒为 0，留着只会让人以为帖子还有赞。
ALTER TABLE forum.topic DROP COLUMN IF EXISTS reaction_count;
