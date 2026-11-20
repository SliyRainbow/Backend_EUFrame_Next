-- Editorial copy is not part of author submissions or article revision payloads.
ALTER TABLE content.article
    ADD COLUMN editor_recommendation varchar(300),
    ADD COLUMN editor_recommendation_by bigint REFERENCES identity.user_account(id) ON DELETE SET NULL,
    ADD COLUMN editor_recommendation_at timestamptz;

CREATE INDEX idx_article_editor_recommendation_by ON content.article(editor_recommendation_by)
    WHERE editor_recommendation_by IS NOT NULL;

COMMENT ON COLUMN content.article.editor_recommendation IS 'Editor-authored section Hero recommendation; independent of the author summary.';
