-- 老站长篇连载帖实测最长约 13 万字符，原 10 万上限不够用；回复上限同步放宽。
ALTER TABLE forum.topic DROP CONSTRAINT ck_forum_topic_content;
ALTER TABLE forum.topic ADD CONSTRAINT ck_forum_topic_content
    CHECK (length(content_html) BETWEEN 1 AND 300000);

ALTER TABLE forum.reply DROP CONSTRAINT ck_forum_reply_content;
ALTER TABLE forum.reply ADD CONSTRAINT ck_forum_reply_content
    CHECK (length(content_html) BETWEEN 1 AND 50000);
