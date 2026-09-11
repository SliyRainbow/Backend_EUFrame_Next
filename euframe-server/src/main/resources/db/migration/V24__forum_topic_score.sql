-- 帖子评分（加分 / 扣分）。
--
-- 老站（子比）的规则，与老库实测一致：
--   * 每个用户对同一帖最多累计 +5 / -5（`bbs_user_score_extra_max`，默认 5）；
--   * 明细按用户存（`zib_other_data.score_detail` = {userId: 净分}），帖子上的分数是明细之和；
--   * 作者名下所有帖子的分数之和，是他在个人页展示的"累计评分"。
-- 老库里这是最大的一块互动数据：245 帖 / 2079 条明细 / 310 人参与，加分合计 3162、扣分 15。
--
-- 为什么单独存明细而不是只存一个总分：
--   * 要能显示"我给这帖加过分吗、加了几分"，并且限制每人的额度；
--   * 总分可以随时从明细重算，反过来不行（这就是上一批互动数据回迁踩过的坑）。
CREATE TABLE forum.topic_score (
    topic_id bigint NOT NULL REFERENCES forum.topic (id) ON DELETE CASCADE,
    user_id bigint NOT NULL,
    -- 单个用户的净分，正数是加分、负数是扣分；上限与老站一致
    score smallint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (topic_id, user_id),
    CONSTRAINT ck_forum_topic_score_range CHECK (score >= -5 AND score <= 5 AND score <> 0)
);

-- "我给哪些帖打过分" + 按作者汇总累计评分都要按 user 反查
CREATE INDEX idx_forum_topic_score_user ON forum.topic_score (user_id);

-- 帖子上的汇总值：列表页要展示、要能排序，不能每次去 SUM 明细
ALTER TABLE forum.topic ADD COLUMN score_total integer DEFAULT 0 NOT NULL;

-- 「最高评分」排序（对齐老站论坛首页的同名栏目）
CREATE INDEX idx_forum_topic_score_rank ON forum.topic (score_total DESC, id DESC)
    WHERE status = 'PUBLISHED';

COMMENT ON TABLE forum.topic_score IS
    '帖子评分明细，每人对每帖累计 ±5；forum.topic.score_total 是本表按帖求和的缓存值。';
