-- 回复点赞：评论区组件复用后每条回复都有点赞位。计数冗余在 reply.reaction_count。
CREATE TABLE forum.reply_reaction (
    reply_id bigint NOT NULL REFERENCES forum.reply (id),
    user_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (reply_id, user_id)
);
