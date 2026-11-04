-- 推荐模块（euframe-recommendation）自己的 schema：浏览历史与隐私开关。
--
-- 点赞、评论、收藏、关注已由各自模块按人按时保存，推荐经契约去读，这里不复制；
-- 唯一新增的事实是「谁在什么时候看过什么」。兴趣画像、作品相似度都由这些事实现算，不落表。
--
-- 锁与耗时：只建新表与索引，不触碰已有表的数据；外键校验对空表是瞬时的。

CREATE SCHEMA recommendation;

-- 浏览历史：每人每部作品一行，再次打开只刷新时间，不追加。
--   * 写入：详情页停留满几秒后由前端上报，ON CONFLICT 更新 last_viewed_at；
--     与上次不在同一个业务日（Asia/Shanghai）时 view_days + 1。
--   * 读取：历史页按 (last_viewed_at, article_id) 倒序 keyset 翻页；画像取最近若干条。
--   * 删除：用户可删单条、清空；保留期外的行由定时任务分批清理（默认 180 天）。
--   * 跨 schema 外键：删账号时一并删掉他的私人历史；作品被物理删除时删行。
--     作品下架、改为私密、超出查看者分级时不删行，只在读取时隐藏——恢复后历史还在。
--     应用内账号与作品都只做软删除，两条级联是运维手工删除时的兜底：按账号级联走主键前缀，
--     按作品级联走 idx_view_history_article（每个外键都要有以它开头的索引，DatabaseMigrationTest 守着这条）。
CREATE TABLE recommendation.view_history (
    user_id        bigint                   NOT NULL,
    article_id     bigint                   NOT NULL,
    last_viewed_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    view_days      integer                  NOT NULL DEFAULT 1,
    CONSTRAINT pk_view_history PRIMARY KEY (user_id, article_id),
    CONSTRAINT ck_view_history_days CHECK (view_days >= 1),
    CONSTRAINT fk_view_history_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT fk_view_history_article FOREIGN KEY (article_id)
        REFERENCES content.article (id) ON DELETE CASCADE
);

COMMENT ON COLUMN recommendation.view_history.view_days IS '在几个不同的业务日打开过：反映「回头看」，同一天刷新多次只算一次';

-- 历史页的 keyset 翻页与「最近 N 条」都是 WHERE user_id = ? ORDER BY last_viewed_at DESC, article_id DESC。
-- 保留期清理按 last_viewed_at 全表扫描分批删（夜间低频任务），暂不为它单独建索引；
-- 表到千万行级再补 (last_viewed_at) 索引。
CREATE INDEX idx_view_history_user_recent
    ON recommendation.view_history (user_id, last_viewed_at DESC, article_id DESC);

-- 外键 fk_view_history_article 的索引：作品被删除时按它找要级联的行，作品行被锁时的外键检查也靠它，
-- 免得这两件事退化成扫全表。
CREATE INDEX idx_view_history_article
    ON recommendation.view_history (article_id);

-- 隐私开关：没有行 = 默认（记录浏览历史、个性化推荐都开）。只在用户改过设置时写入。
--   * history_enabled = false：停止记录新的浏览，已有历史保留（清空是另一个动作）。
--   * personalized_enabled = false：「推荐」退回与游客相同的热度排序，不再使用他的任何个人数据
--     （《互联网信息服务算法推荐管理规定》第十七条：提供不针对个人特征的选项）。
CREATE TABLE recommendation.privacy_setting (
    user_id              bigint                   NOT NULL,
    history_enabled      boolean                  NOT NULL DEFAULT true,
    personalized_enabled boolean                  NOT NULL DEFAULT true,
    updated_at           timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_privacy_setting PRIMARY KEY (user_id),
    CONSTRAINT fk_privacy_setting_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE
);
