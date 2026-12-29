-- Per-user, per-work reading progress for multi-chapter literature works.
-- Stores the last read chapter, clamped vertical scroll ratio [0, 1], and last-write-wins timestamp.
CREATE TABLE content.literature_reading_progress (
    user_id      bigint NOT NULL,
    article_id   bigint NOT NULL,
    chapter_id   bigint NOT NULL,
    scroll_ratio double precision NOT NULL DEFAULT 0,
    updated_at   timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_literature_reading_progress PRIMARY KEY (user_id, article_id),
    CONSTRAINT ck_literature_reading_progress_scroll_ratio CHECK (scroll_ratio >= 0 AND scroll_ratio <= 1),
    CONSTRAINT fk_literature_reading_progress_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    CONSTRAINT fk_literature_reading_progress_article FOREIGN KEY (article_id)
        REFERENCES content.literature_article (article_id) ON DELETE CASCADE,
    CONSTRAINT fk_literature_reading_progress_chapter FOREIGN KEY (chapter_id)
        REFERENCES content.literature_chapter (id) ON DELETE CASCADE
);

CREATE INDEX idx_literature_reading_progress_user_updated
    ON content.literature_reading_progress (user_id, updated_at DESC);

CREATE INDEX idx_literature_reading_progress_article
    ON content.literature_reading_progress (article_id);

CREATE INDEX idx_literature_reading_progress_chapter
    ON content.literature_reading_progress (chapter_id);

COMMENT ON TABLE content.literature_reading_progress IS
    '登录用户的文学作品阅读进度：按 (user_id, article_id) 保存当前章节、归一化滚动比例 [0, 1] 与更新时间。';
