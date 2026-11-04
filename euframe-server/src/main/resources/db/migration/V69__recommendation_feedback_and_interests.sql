-- 推荐第四步：用户对推荐的明确控制——「不感兴趣」、兴趣引导、兴趣标签管理。
-- 《互联网信息服务算法推荐管理规定》第十七条要求提供「选择或者删除用于算法推荐服务的针对其个人特征的用户标签」的功能。
--
-- 这些都是用户明确说出来的偏好，不是行为的派生，所以落库；兴趣画像照旧现算，这几张表只是它的输入。
-- 每张表都按人读（主键以 user_id 开头）；跨 schema 外键引用账号、作品、标签，删账号时一并删掉他的偏好。
-- 引用标签的那些：标签被后台并成别的标签的同义词时这里不动，读的时候经内容模块换成规范标签（见 V67）。
--
-- 锁与耗时：只建新表与索引，不触碰已有表的数据。

-- 不感兴趣 · 这部作品：推荐里整部排除。只管推荐，不影响搜索、频道列表和关注动态。
CREATE TABLE recommendation.dismissed_article (
    user_id      bigint                   NOT NULL,
    article_id   bigint                   NOT NULL,
    dismissed_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_dismissed_article PRIMARY KEY (user_id, article_id),
    CONSTRAINT fk_dismissed_article_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT fk_dismissed_article_article FOREIGN KEY (article_id)
        REFERENCES content.article (id) ON DELETE CASCADE
);

-- 管理页按时间倒序翻页、推荐时取最近若干条、超出上限时删最早的：都是 WHERE user_id = ? ORDER BY dismissed_at DESC。
CREATE INDEX idx_dismissed_article_user_recent
    ON recommendation.dismissed_article (user_id, dismissed_at DESC, article_id DESC);
-- 外键 fk_dismissed_article_article 的索引。
CREATE INDEX idx_dismissed_article_article ON recommendation.dismissed_article (article_id);

-- 不感兴趣 · 这位作者：他的作品不再出现在推荐里。关注了的人照样出现在关注动态——那是他自己订的。
CREATE TABLE recommendation.muted_author (
    user_id   bigint                   NOT NULL,
    author_id bigint                   NOT NULL,
    muted_at  timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_muted_author PRIMARY KEY (user_id, author_id),
    CONSTRAINT ck_muted_author_not_self CHECK (user_id <> author_id),
    CONSTRAINT fk_muted_author_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT fk_muted_author_author FOREIGN KEY (author_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE
);

CREATE INDEX idx_muted_author_author ON recommendation.muted_author (author_id);

-- 不感兴趣 · 这个标签，以及在兴趣标签管理里删掉的标签：画像里不再用它，带它的作品明显往后排。
-- 只降权不整部排除：一部作品挂着十几二十个标签，按单个标签整部排除误伤太多。
CREATE TABLE recommendation.muted_tag (
    user_id  bigint                   NOT NULL,
    tag_id   bigint                   NOT NULL,
    muted_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_muted_tag PRIMARY KEY (user_id, tag_id),
    CONSTRAINT fk_muted_tag_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT fk_muted_tag_tag FOREIGN KEY (tag_id)
        REFERENCES content.tag (id) ON DELETE CASCADE
);

CREATE INDEX idx_muted_tag_tag ON recommendation.muted_tag (tag_id);

-- 兴趣引导的选项：后台挑出来给用户选的标签，按 position 排。没有配置时不弹引导。
CREATE TABLE recommendation.interest_option (
    tag_id     bigint                   NOT NULL,
    position   integer                  NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_interest_option PRIMARY KEY (tag_id),
    CONSTRAINT ck_interest_option_position CHECK (position >= 0),
    CONSTRAINT fk_interest_option_tag FOREIGN KEY (tag_id)
        REFERENCES content.tag (id) ON DELETE CASCADE
);

-- 他自己选的兴趣：画像里一直给它一份权重，直到他删掉。
CREATE TABLE recommendation.declared_interest (
    user_id     bigint                   NOT NULL,
    tag_id      bigint                   NOT NULL,
    declared_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_declared_interest PRIMARY KEY (user_id, tag_id),
    CONSTRAINT fk_declared_interest_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT fk_declared_interest_tag FOREIGN KEY (tag_id)
        REFERENCES content.tag (id) ON DELETE CASCADE
);

CREATE INDEX idx_declared_interest_tag ON recommendation.declared_interest (tag_id);

-- 兴趣引导答过没有（选了，或者点了跳过）：答过就不再弹。之后在推荐管理里随时可以改选的兴趣。
CREATE TABLE recommendation.interest_onboarding (
    user_id     bigint                   NOT NULL,
    answered_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_interest_onboarding PRIMARY KEY (user_id),
    CONSTRAINT fk_interest_onboarding_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE
);
