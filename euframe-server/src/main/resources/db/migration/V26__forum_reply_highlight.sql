-- 精彩回复（版主把某条回复标为"精彩"，帖子顶部单独展示）。
--
-- 老站是 `commentmeta.is_hot`，实测用了 34 条。我们此前只有点赞，
-- 版主没有任何办法把一条真正有价值的回复提到显眼位置。
ALTER TABLE forum.reply ADD COLUMN highlighted boolean DEFAULT false NOT NULL;

-- 帖子详情要单独查"本帖的精彩回复"，条数极少，部分索引足够
CREATE INDEX idx_forum_reply_highlighted ON forum.reply (topic_id, id)
    WHERE highlighted AND status = 'PUBLISHED';

COMMENT ON COLUMN forum.reply.highlighted IS '版主标记的精彩回复，在帖子详情顶部单独成块展示。';
