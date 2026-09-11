-- 论坛的被动奖励：帖子被加分、被设为精华。
--
-- 老站对这两件事都发积分/经验（postmeta 里的 `_user_integral_score_extra`、`_user_integral_essence`
-- 就是发放记录），我们此前只奖励"发帖/回帖"这两个主动动作，
-- 于是「写得好」这件事在成长体系里没有任何回报。
--
-- 额度按现有两条规则的量级给：发帖 10 经验 / 5 积分、回帖 2/1。
-- 被加分是高频事件（一帖可以被很多人加），daily_limit 卡在 10 次；
-- 精华是低频强信号，给得高一点、每天最多 3 次。
INSERT INTO growth.task_rule (task_code, name, description, exp_reward, points_reward, daily_limit, type, is_active)
VALUES
    ('FORUM_TOPIC_SCORED', '帖子被加分', '你的帖子获得他人加分', 3, 2, 10, 'DAILY', true),
    ('FORUM_TOPIC_FEATURED', '帖子被加精', '你的帖子被版主设为精华', 30, 20, 3, 'DAILY', true)
ON CONFLICT (task_code) DO NOTHING;

-- V25 落列时把 hot_score 说成"静态互动分"，实现时改成了「静态分 + 随时间衰减的新帖加成」的最终排序值。
-- 迁移文件不能改，这里把列注释更新成实际语义，免得后来人照着旧注释理解。
COMMENT ON COLUMN forum.topic.hot_score IS
    '热度排序值 = 静态互动分（浏览/收藏/回复/点赞/评分加权）+ 随时间衰减的新帖加成；'
    '由 ForumTopicService 每 10 分钟重算，发帖/回帖/评分时会即时刷新单帖。';
