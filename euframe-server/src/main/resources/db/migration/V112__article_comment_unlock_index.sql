-- Reply-restricted bodies consult the current visible comments, including imported comments.
-- This is a business lookup index, not a duplicate participation/history table.
CREATE INDEX idx_comment_article_user_visible
    ON interaction.comment (article_id, user_id) WHERE status = 'VISIBLE';
