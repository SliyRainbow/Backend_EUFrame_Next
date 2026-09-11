-- Completed idempotency records must keep their article reference; hard deletion would also
-- violate ck_article_command_completion. Articles use soft deletion, so reject hard deletion.
ALTER TABLE content.article_command
    DROP CONSTRAINT fk_article_command_article,
    ADD CONSTRAINT fk_article_command_article
        FOREIGN KEY (article_id) REFERENCES content.article(id) ON DELETE RESTRICT NOT VALID;

ALTER TABLE content.article_command
    VALIDATE CONSTRAINT fk_article_command_article;
