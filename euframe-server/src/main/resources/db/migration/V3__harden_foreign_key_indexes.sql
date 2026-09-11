-- Fail fast rather than waiting indefinitely for a lock during application startup.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_article_command_article
    ON content.article_command (article_id)
    WHERE article_id IS NOT NULL;

CREATE INDEX idx_experience_entry_operator
    ON growth.experience_entry (operator_user_id)
    WHERE operator_user_id IS NOT NULL;

CREATE INDEX idx_reward_fact_operator
    ON growth.reward_fact (operator_user_id)
    WHERE operator_user_id IS NOT NULL;

CREATE INDEX idx_comment_reply_user
    ON interaction.comment (reply_to_user_id)
    WHERE reply_to_user_id IS NOT NULL;

-- The UNIQUE constraint already owns an equivalent btree index.
DROP INDEX IF EXISTS growth.idx_signin_user_date;
DROP INDEX IF EXISTS growth.uk_tb_user_signin_record_user_date;
