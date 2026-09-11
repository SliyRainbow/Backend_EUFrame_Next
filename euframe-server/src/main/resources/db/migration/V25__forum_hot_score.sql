-- 热度改成「静态互动分 + 随时间衰减的新帖加成」，对齐老站（子比）的 recommend_score / dynamic_score。
--
-- 现状问题：热度排序是 `reaction_count * 3 + reply_count * 2`，没有任何时间因素，
-- 于是三年前那批高回复的老帖永远压在最上面，新帖再热也翻不上来。
--
-- 老站的做法（inc/functions/bbs/inc/posts.php，两段）：
--   静态分 recommend_score = 浏览×1 + 收藏×10 + 回复×5 + 加分×10 − 扣分×10
--   排序值 dynamic_score  = 静态分 + 时间加成，时间加成从 M=max(静态分)+10 起分三段线性衰减：
--       ≤24 小时      ：M 起，按小时扣掉 M 的 10%/24
--       24 小时~7 天  ：0.9M 起，按天扣掉 0.9M 的 50%/7
--       7 天~3 个月   ：0.45M 起，按月扣完
--       再往后        ：加成为 0，纯看静态分
--   效果是新帖必定排在最前，然后几个月内平滑退场。
--
-- 这里只落静态分（可预计算、可建索引）；时间加成是 now() 的函数，放在查询里算。
ALTER TABLE forum.topic ADD COLUMN hot_score integer DEFAULT 0 NOT NULL;

-- 旧索引的表达式已经不是排序键了，留着只会误导
DROP INDEX IF EXISTS forum.idx_forum_topic_hot;

CREATE INDEX idx_forum_topic_hot ON forum.topic (hot_score DESC, id DESC)
    WHERE status = 'PUBLISHED';

-- 首次填充：与 ForumTopicService 定时重算用的是同一个公式（系数见 app.forum.hot.*）
UPDATE forum.topic
   SET hot_score = view_count * 1
                 + favorite_count * 10
                 + reply_count * 5
                 + reaction_count * 3
                 + GREATEST(score_total, 0) * 10
                 + LEAST(score_total, 0) * 10
 WHERE status = 'PUBLISHED';

COMMENT ON COLUMN forum.topic.hot_score IS
    '静态互动分（浏览/收藏/回复/点赞/评分加权），由 ForumTopicService 定时重算；排序时再叠加随时间衰减的新帖加成。';
