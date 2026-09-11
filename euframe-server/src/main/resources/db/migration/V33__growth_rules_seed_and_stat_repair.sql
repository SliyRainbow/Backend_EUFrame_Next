-- 三件迁移遗留的修复，外加一张纯开销表的清理。
--
-- 1) growth.level_rule 补主键/唯一键并种入等级阈值 —— 修一个正在发生的降级 bug
-- 2) growth.sign_in_config 补主键/唯一键并种入 7 天周期
-- 3) content.article_stat 三个冗余计数按明细表重算
-- 4) 删 content.video_article（唯一列从未被读取）


-- ============================================================================
-- 1) growth.level_rule
-- ============================================================================
--
-- 【为什么紧急】UserGrowthService.resolveLevel() 在本表为空时恒返回 1：
--
--     levelRules.findAllByOrderByMinExpDesc().stream()
--         .filter(rule -> experience >= rule.getMinExp())
--         .map(LevelRule::getLevel).findFirst().orElse(1);   // ← 空表走 orElse(1)
--
-- 而 distributeRewards() 在任何经验变动时都会 growth.setLevel(resolveLevel(after))，
-- 且现有 4 条 task_rule 的 exp_reward 全部 > 0。
-- 也就是说：现有 140 个 2–5 级用户，下次发帖/回帖/被加分就会被静默降到 1 级。
--
-- 【阈值怎么来的】不是猜的，是从已迁移数据反推并验证过的。
-- 假设 0/1000/3000/6000/10000，对 3424 个 user_growth_account 逐行比对
-- stored_level 与 derived_level：命中 3420 行（99.88%）。
-- 4 个不匹配全是 stored=1 但 derived>1（老站 level meta 陈旧未重算），
-- 本次补种子后它们会被正确上调，不会有任何用户被降级。
-- 交叉验证：各级 experience 上界分别为 2979 / 5955 / 9742，全部紧贴阈值下方。
--
-- 【等级名是占位】名称与图标只是占位，管理端 /api/admin/growth/levels 可随时改名，
-- 不要在代码里依赖这些字符串。

-- 本表与 sign_in_config 是 growth schema 里唯一两张**连主键都没有**的表。
-- V1 基线由 pg_dump 生成时它们就没有约束，而 LevelRule 实体明明写了
-- @Column(unique = true) —— Hibernate 的 ddl-auto: validate 只校验列和类型、
-- 不校验约束，所以这个偏差一直没被发现。这里补齐，让库与实体一致。
ALTER TABLE growth.level_rule ADD CONSTRAINT pk_level_rule PRIMARY KEY (id);
ALTER TABLE growth.level_rule ADD CONSTRAINT uk_level_rule_level UNIQUE (level);
ALTER TABLE growth.level_rule ADD CONSTRAINT ck_level_rule_non_negative
    CHECK (level >= 1 AND min_exp >= 0);

INSERT INTO growth.level_rule (level, min_exp, name) VALUES
    (1,     0, '新驻'),
    (2,  1000, '常驻'),
    (3,  3000, '资深'),
    (4,  6000, '核心'),
    (5, 10000, '传奇')
ON CONFLICT (level) DO NOTHING;

COMMENT ON TABLE growth.level_rule IS
    '等级阈值规则。min_exp 是达到该等级所需的最低经验；UserGrowthService.resolveLevel() '
    '取满足 experience >= min_exp 的最高等级。本表为空会让所有用户被判为 1 级，不可清空。';


-- ============================================================================
-- 2) growth.sign_in_config
-- ============================================================================
--
-- 老站确实有签到：usermeta 里 checkin_continuous_day / checkin_all_day 各 1694 条，
-- 连续天数最高到 199（没有周期上限）。但奖励配置存在 theme_mods_zibll 的序列化大
-- blob 里，无法可靠解析，所以这里给一份默认周期，管理端
-- /api/admin/growth/signin 可调。
--
-- 【为什么第 1–6 天是 5/5】UserGrowthService 在本表为空时用
-- DEFAULT_REWARD_EXP = DEFAULT_REWARD_POINTS = 5 兜底，也就是现在每天固定 5/5。
-- 种子沿用 5/5 作为基准，只在周期末（第 7 天）加奖励——这样对已有签到记录的用户
-- 来说只增不减，不会出现"签到奖励怎么变少了"的观感回退。
ALTER TABLE growth.sign_in_config ADD CONSTRAINT pk_sign_in_config PRIMARY KEY (id);
ALTER TABLE growth.sign_in_config ADD CONSTRAINT uk_sign_in_config_day UNIQUE (day_number);
ALTER TABLE growth.sign_in_config ADD CONSTRAINT ck_sign_in_config_day
    CHECK (day_number >= 1 AND day_number <= 31);
ALTER TABLE growth.sign_in_config ADD CONSTRAINT ck_sign_in_config_reward
    CHECK (COALESCE(reward_exp, 0) >= 0 AND COALESCE(reward_points, 0) >= 0);

INSERT INTO growth.sign_in_config (day_number, reward_exp, reward_points, is_cycle_end) VALUES
    (1,  5,  5, false),
    (2,  5,  5, false),
    (3,  5,  5, false),
    (4,  5,  5, false),
    (5,  5,  5, false),
    (6,  5,  5, false),
    (7, 15, 15, true)
ON CONFLICT (day_number) DO NOTHING;

COMMENT ON TABLE growth.sign_in_config IS
    '签到周期奖励配置。周期长度 = max(day_number)；UserGrowthService 按连续天数在周期内'
    '取模定位当天奖励。为空时回退到硬编码的 5 经验 / 5 积分。';


-- ============================================================================
-- 3) content.article_stat 冗余计数重算
-- ============================================================================
--
-- 迁移时这三个计数是按 WordPress 的汇总 meta 写的，但逐行明细只迁进来一部分，
-- 于是缓存值系统性偏高：
--   like_count      缓存合计 4820 vs 明细 3215（476 行偏高、0 行偏低）
--   favorite_count  缓存合计 1466 vs 明细 1394（55 行不符）
--   comment_count   2 行不符（article 1072 挂着 1 条不存在的评论；
--                   article 963 的那条评论是 DELETED 状态却没被计入）
--
-- 运行时维护逻辑本身是正确的，已逐条核对，不需要改代码：
--   like_count      JdbcInteractionPersistenceAdapter.addArticleLike / removeArticleLike
--                   单条 CTE 原子更新，且 WHERE EXISTS (SELECT 1 FROM inserted) 保证
--                   重复点赞不会重复计数
--   favorite_count  JdbcCollectionPersistenceAdapter，同款 CTE 写法
--   comment_count   插入评论时 +1
--
-- 重算口径严格对齐运行时语义（这点很关键，口径错了等于引入新的不一致）：
--   like_count      只数 reaction_type = 'LIKE'。addArticleLike 写死插入 'LIKE'，
--                   虽然 CHECK 还允许 LOVE / HELPFUL，但目前 3215 行 100% 是 LIKE。
--   favorite_count  只数**默认收藏夹**里的条目（c.is_default）。
--                   collection_article 全表 1394 行，运行时只对默认收藏夹增减计数。
--   comment_count   只数 status = 'VISIBLE'。interaction 模块目前没有评论删除接口，
--                   那 1 条 DELETED 是迁移带进来的；按可见口径重算才与前台展示一致。
--                   将来加删除接口时，记得同事务递减本列。
WITH recomputed AS (
    SELECT s.article_id,
           COALESCE(r.n, 0) AS like_count,
           COALESCE(f.n, 0) AS favorite_count,
           COALESCE(c.n, 0) AS comment_count
    FROM content.article_stat s
    LEFT JOIN (
        SELECT article_id, count(*) AS n
        FROM interaction.article_reaction
        WHERE reaction_type = 'LIKE'
        GROUP BY article_id
    ) r ON r.article_id = s.article_id
    LEFT JOIN (
        SELECT ca.article_id, count(*) AS n
        FROM collection.collection_article ca
        JOIN collection.user_collection uc ON uc.id = ca.collection_id AND uc.is_default
        GROUP BY ca.article_id
    ) f ON f.article_id = s.article_id
    LEFT JOIN (
        SELECT article_id, count(*) AS n
        FROM interaction.comment
        WHERE status = 'VISIBLE'
        GROUP BY article_id
    ) c ON c.article_id = s.article_id
)
UPDATE content.article_stat s
SET like_count = x.like_count,
    favorite_count = x.favorite_count,
    comment_count = x.comment_count,
    updated_at = CURRENT_TIMESTAMP
FROM recomputed x
WHERE s.article_id = x.article_id
  AND (s.like_count, s.favorite_count, s.comment_count)
      IS DISTINCT FROM (x.like_count, x.favorite_count, x.comment_count);


-- ============================================================================
-- 4) 删 content.video_article.episode_layout（只删列，表必须留）
-- ============================================================================
--
-- episode_layout 是死列：659 行全部为默认值 'LIST'，全代码库（含前端）检索确认
-- 除迁移脚本外无任何读写——领域模型 VideoContent 只有 episodes 一个字段，
-- 前端也没有任何 SEASON / episodeLayout 概念。CHECK 里那个 'SEASON' 分支
-- 从未被使用过，属于设想但没做的功能。
--
-- ⚠️ 表本身是**承重结构，绝对不能删**。
--
-- 五张扩展表不是"存在性标记"，而是类型安全的外键锚点。子表的外键指向的是
-- 扩展表，不是 content.article：
--
--     video_episode.article_id  → video_article.article_id
--     music_track.article_id    → music_article.article_id
--     gallery_image.article_id  → gallery_article.article_id
--     game_package.article_id   → game_article.article_id
--
-- 配合扩展表上的 enforce_article_extension_type('VIDEO') 触发器，构成两层保证：
--   1. 触发器：video_article 行只能挂在 article_type='VIDEO' 的文章上
--   2. 外键：  video_episode 行只能挂在有 video_article 行的文章上
--   ⇒ 把视频分集挂到音乐文章上，在结构上不可能发生。
--
-- 同理 JdbcContentArticleReader.readVideoContent 里那次 requireExtension()
-- 的 EXISTS 检查也要保留：其它四类扩展表因为要读真实列（word_count / album_title /
-- layout_style / developer）而自带缺行检测，VIDEO 没有可读的列，这次显式 EXISTS
-- 就是它唯一的完整性检查。代价是一次主键查找，可以忽略。
--
-- 另注：gallery_article.layout_style 同样全是默认值 MASONRY，但那一列**确实在用**——
-- 一路传到 GalleryImageCollection.vue，MASONRY / GRID / SLIDESHOW 切换三套 CSS 布局。
-- 不要类推着一起删。
ALTER TABLE content.video_article DROP CONSTRAINT IF EXISTS ck_video_article_layout;
ALTER TABLE content.video_article DROP COLUMN IF EXISTS episode_layout;

COMMENT ON TABLE content.video_article IS
    'VIDEO 类型的扩展锚点。当前没有自有业务列，但**不可删除**：'
    'video_episode.article_id 的外键指向本表，配合 enforce_article_extension_type 触发器'
    '共同保证「视频分集只能挂在 VIDEO 文章下」。删表会让该保证失效。';
