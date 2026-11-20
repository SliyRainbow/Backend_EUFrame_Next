CREATE TABLE forum.home_highlight (
    position smallint PRIMARY KEY CHECK (position BETWEEN 1 AND 5),
    topic_id bigint REFERENCES forum.topic(id) ON DELETE SET NULL,
    recommendation varchar(160) NOT NULL DEFAULT '',
    enabled boolean NOT NULL DEFAULT false,
    starts_at timestamptz,
    ends_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_by bigint REFERENCES identity.user_account(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_forum_home_highlight_topic UNIQUE (topic_id) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT ck_forum_home_highlight_window CHECK (starts_at IS NULL OR ends_at IS NULL OR ends_at > starts_at)
);

CREATE INDEX idx_forum_home_highlight_editor ON forum.home_highlight(updated_by);

COMMENT ON TABLE forum.home_highlight IS '论坛首页的五个独立运营展示位；不改变帖子精华、置顶或阅读权限。';
COMMENT ON COLUMN forum.home_highlight.position IS '展示顺序。固定五行按此顺序锁定，保证整组编辑及交换位置的原子性。';
COMMENT ON COLUMN forum.home_highlight.version IS '整组保存时逐行核验的乐观锁版本，防止覆盖其他编辑的修改。';

INSERT INTO forum.home_highlight(position) SELECT generate_series(1, 5);
