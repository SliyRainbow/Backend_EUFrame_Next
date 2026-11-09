-- Rebuild a derived display pointer from actual replies. A missing account is not
-- evidence that a numeric source ID belongs to any current account.
WITH latest AS (
    SELECT t.id, r.author_id,
           COALESCE(r.created_at, t.published_at, t.created_at) AS replied_at
    FROM forum.topic t
    LEFT JOIN LATERAL (
        SELECT r.author_id, r.created_at FROM forum.reply r
        WHERE r.topic_id=t.id AND r.status='PUBLISHED'
        ORDER BY r.created_at DESC,r.id DESC LIMIT 1
    ) r ON true
)
UPDATE forum.topic t
SET last_reply_user_id=l.author_id, last_reply_at=l.replied_at
FROM latest l
WHERE t.id=l.id AND (t.last_reply_user_id,t.last_reply_at)
    IS DISTINCT FROM (l.author_id,l.replied_at);

-- Optional display actor can disappear; the notification and recipient remain.
UPDATE message.notification n SET actor_id=NULL
WHERE actor_id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM identity.user_account u WHERE u.id=n.actor_id);

-- Authored content and moderation facts prevent physical account deletion.
-- Count-bearing interactions also restrict deletion, so their counters cannot drift.
-- Personal notifications can disappear with their owner. Historical audit actors
-- and polymorphic event targets are deliberately not converted to live references.
ALTER TABLE forum.topic
    ADD CONSTRAINT fk_forum_topic_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_forum_topic_last_reply_user FOREIGN KEY (last_reply_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;
ALTER TABLE forum.reply
    ADD CONSTRAINT fk_forum_reply_author FOREIGN KEY (author_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_forum_reply_to_user FOREIGN KEY (reply_to_user_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;
ALTER TABLE forum.board_follow
    ADD CONSTRAINT fk_forum_board_follow_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;
ALTER TABLE forum.board_moderator
    ADD CONSTRAINT fk_forum_board_moderator_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;
ALTER TABLE forum.moderator_application
    ADD CONSTRAINT fk_forum_moderator_application_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE;
ALTER TABLE forum.poll_vote
    ADD CONSTRAINT fk_forum_poll_vote_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;
ALTER TABLE forum.reply_reaction
    ADD CONSTRAINT fk_forum_reply_reaction_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;
ALTER TABLE forum.topic_favorite
    ADD CONSTRAINT fk_forum_topic_favorite_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;
ALTER TABLE forum.topic_score
    ADD CONSTRAINT fk_forum_topic_score_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;
ALTER TABLE message.notification
    ADD CONSTRAINT fk_notification_recipient FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_notification_actor FOREIGN KEY (actor_id) REFERENCES identity.user_account(id) ON DELETE SET NULL;
ALTER TABLE moderation.report
    ADD CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;
ALTER TABLE moderation.user_sanction
    ADD CONSTRAINT fk_user_sanction_user FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE RESTRICT;

CREATE INDEX idx_forum_reply_author ON forum.reply (author_id);
CREATE INDEX idx_forum_reply_to_user ON forum.reply (reply_to_user_id) WHERE reply_to_user_id IS NOT NULL;
CREATE INDEX idx_forum_reply_latest ON forum.reply (topic_id,created_at DESC,id DESC) WHERE status='PUBLISHED';
CREATE INDEX idx_forum_topic_last_reply_user ON forum.topic (last_reply_user_id) WHERE last_reply_user_id IS NOT NULL;
CREATE INDEX idx_forum_moderator_application_user ON forum.moderator_application (user_id);
CREATE INDEX idx_forum_poll_vote_user ON forum.poll_vote (user_id);
CREATE INDEX idx_forum_reply_reaction_user ON forum.reply_reaction (user_id);
CREATE INDEX idx_notification_actor ON message.notification (actor_id) WHERE actor_id IS NOT NULL;
CREATE INDEX idx_report_reporter ON moderation.report (reporter_id);

-- Broaden seven existing lookup indexes to cover non-visible/deleted children
-- during FK checks too, without adding redundant indexes with the same leading key.
DROP INDEX content.idx_article_author_latest;
CREATE INDEX idx_article_author_latest ON content.article (author_id,deleted_at,created_at DESC,id DESC);
DROP INDEX content.idx_article_cover_asset;
CREATE INDEX idx_article_cover_asset ON content.article (cover_asset_id,deleted_at) WHERE cover_asset_id IS NOT NULL;
CREATE INDEX idx_forum_moderator_application_board ON forum.moderator_application (board_id);
DROP INDEX identity.idx_auth_session_user_family;
CREATE INDEX idx_auth_session_user_family ON identity.auth_session (user_id,revoked_at,family_id);
DROP INDEX interaction.idx_comment_article_latest;
CREATE INDEX idx_comment_article_latest ON interaction.comment (article_id,status,created_at DESC,id DESC);
DROP INDEX interaction.idx_comment_user_latest;
CREATE INDEX idx_comment_user_latest ON interaction.comment (user_id,status,created_at DESC,id DESC);
DROP INDEX message.idx_danmaku_episode_timeline;
CREATE INDEX idx_danmaku_episode_timeline ON message.danmaku (episode_id,status,video_time_ms,id);

COMMENT ON COLUMN forum.topic.last_reply_user_id IS
    'Derived author of the latest published reply, ordered by created_at and id; null when no published replies remain.';
COMMENT ON COLUMN message.notification.actor_id IS
    'Optional live display reference; deleting an actor clears it without deleting the recipient notification.';
