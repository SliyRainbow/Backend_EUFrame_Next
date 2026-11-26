-- 为评论管理后台「待审核」列表与待办计数建立局部复合索引，避免在海量可见评论中扫描稀疏待审记录
CREATE INDEX idx_comment_pending_latest
    ON interaction.comment (created_at DESC, id DESC)
    WHERE status = 'PENDING';
