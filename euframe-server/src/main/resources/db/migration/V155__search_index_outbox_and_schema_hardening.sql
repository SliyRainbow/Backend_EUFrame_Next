-- 全文检索增量脏队列（CDC Outbox）架构、高频检索复合/部分索引、第三范式与级联约束加固。
--
-- 设计背景：
-- 1. content.article.updated_at 在领域模型中代表「创作者最后一次编辑作品正文的时间」，审核下架（takeDown）、
--    软删除（softDelete）与论坛移帖（moveToBoard）按业务语义不修改 updated_at；
-- 2. 采用独立于业务时间戳的去重脏队列（system.search_index_dirty）+ 列级触发器记录所有影响检索可见性或文本内容的变更，
--    使后台 5 秒增量同步在空闲期仅执行空表主键探测（零主表顺序扫描），同时确保软删、下架、物理删除、作者状态变更与停机重启零遗漏。

CREATE SEQUENCE system.search_index_dirty_seq START WITH 1 INCREMENT BY 1 CACHE 64;

CREATE TABLE system.search_index_dirty (
    scope        varchar(16) NOT NULL,
    target_id    bigint      NOT NULL,
    revision_seq bigint      NOT NULL DEFAULT nextval('system.search_index_dirty_seq'),
    CONSTRAINT pk_search_index_dirty PRIMARY KEY (scope, target_id),
    CONSTRAINT ck_search_index_dirty_scope CHECK (scope IN ('ARTICLE', 'FORUM_TOPIC', 'SYNONYMS'))
);

COMMENT ON TABLE system.search_index_dirty IS '外部全文检索引擎增量同步脏队列：按 (scope, target_id) 自动去重并以单调递增 revision_seq 防并发覆盖';

CREATE INDEX idx_search_index_dirty_poll
    ON system.search_index_dirty (scope, revision_seq, target_id);

CREATE OR REPLACE FUNCTION system.mark_search_dirty(p_scope varchar, p_target_id bigint)
    RETURNS void
    LANGUAGE sql
AS $$
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    VALUES (p_scope, p_target_id, nextval('system.search_index_dirty_seq'))
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_article_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM system.mark_search_dirty('ARTICLE', COALESCE(NEW.id, OLD.id));
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_article_child_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM system.mark_search_dirty('ARTICLE', OLD.article_id);
    ELSIF TG_OP = 'UPDATE' AND OLD.article_id IS DISTINCT FROM NEW.article_id THEN
        PERFORM system.mark_search_dirty('ARTICLE', OLD.article_id);
        PERFORM system.mark_search_dirty('ARTICLE', NEW.article_id);
    ELSE
        PERFORM system.mark_search_dirty('ARTICLE', NEW.article_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_tag_synonyms_dirty_stmt()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM system.mark_search_dirty('SYNONYMS', 0);
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_content_tag_renamed_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'ARTICLE', at.article_id, nextval('system.search_index_dirty_seq')
    FROM content.article_tag at
    WHERE at.tag_id = NEW.id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_tag_alias_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    v_canonical_old bigint := CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN OLD.canonical_tag_id END;
    v_canonical_new bigint := CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN NEW.canonical_tag_id END;
    v_alias_old     bigint := CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN OLD.tag_id END;
    v_alias_new     bigint := CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN NEW.tag_id END;
BEGIN
    PERFORM system.mark_search_dirty('SYNONYMS', 0);
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT DISTINCT 'ARTICLE', at.article_id, nextval('system.search_index_dirty_seq')
    FROM content.article_tag at
    WHERE at.tag_id IN (v_canonical_old, v_canonical_new, v_alias_old, v_alias_new)
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_forum_topic_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM system.mark_search_dirty('FORUM_TOPIC', COALESCE(NEW.id, OLD.id));
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_forum_topic_child_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM system.mark_search_dirty('FORUM_TOPIC', OLD.topic_id);
    ELSIF TG_OP = 'UPDATE' AND OLD.topic_id IS DISTINCT FROM NEW.topic_id THEN
        PERFORM system.mark_search_dirty('FORUM_TOPIC', OLD.topic_id);
        PERFORM system.mark_search_dirty('FORUM_TOPIC', NEW.topic_id);
    ELSE
        PERFORM system.mark_search_dirty('FORUM_TOPIC', NEW.topic_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_forum_tag_renamed_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'FORUM_TOPIC', tt.topic_id, nextval('system.search_index_dirty_seq')
    FROM forum.topic_tag tt
    WHERE tt.tag_id = NEW.id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_forum_board_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'FORUM_TOPIC', t.id, nextval('system.search_index_dirty_seq')
    FROM forum.topic t
    WHERE t.board_id = NEW.id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION system.trg_mark_author_search_dirty()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    v_author_id bigint := COALESCE(NEW.id, OLD.id);
BEGIN
    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'ARTICLE', a.id, nextval('system.search_index_dirty_seq')
    FROM content.article a
    WHERE a.author_id = v_author_id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;

    INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
    SELECT 'FORUM_TOPIC', t.id, nextval('system.search_index_dirty_seq')
    FROM forum.topic t
    WHERE t.author_id = v_author_id
    ON CONFLICT (scope, target_id) DO UPDATE
        SET revision_seq = EXCLUDED.revision_seq;
    RETURN NULL;
END;
$$;

-- 作品与附属元数据列级触发器（忽略浏览量等不影响全文索引与热度排序的高频更新）
CREATE TRIGGER trg_article_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF author_id, title, summary, search_text, article_type, status, visibility, content_rating, published_at, deleted_at
    ON content.article
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_search_dirty();

CREATE TRIGGER trg_article_stat_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF like_count
    ON content.article_stat
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_article_tag_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF article_id, tag_id
    ON content.article_tag
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_article_credit_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF article_id, credited_name
    ON content.article_credit
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_literature_chapter_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF article_id, title, search_text, "position"
    ON content.literature_chapter
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_music_article_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF article_id, album_title, album_artist
    ON content.music_article
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_music_track_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF article_id, title, artist
    ON content.music_track
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_game_article_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF article_id, developer, engine
    ON content.game_article
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_article_child_search_dirty();

CREATE TRIGGER trg_content_tag_synonyms_dirty
    AFTER INSERT OR DELETE OR UPDATE OF name, normalized_name
    ON content.tag
    FOR EACH STATEMENT EXECUTE FUNCTION system.trg_mark_tag_synonyms_dirty_stmt();

CREATE TRIGGER trg_content_tag_renamed_dirty
    AFTER UPDATE OF name
    ON content.tag
    FOR EACH ROW
    WHEN (OLD.name IS DISTINCT FROM NEW.name)
    EXECUTE FUNCTION system.trg_mark_content_tag_renamed_dirty();

CREATE TRIGGER trg_content_tag_alias_search_dirty
    AFTER INSERT OR DELETE OR UPDATE
    ON content.tag_alias
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_tag_alias_search_dirty();

-- 论坛帖子、标签与版块状态/门槛变更触发器（忽略帖子 view_count/hot_score 及版块 topic_count/reply_count 变更）
CREATE TRIGGER trg_forum_topic_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF board_id, author_id, title, search_text, status, view_access, last_reply_at
    ON forum.topic
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_forum_topic_search_dirty();

CREATE TRIGGER trg_forum_topic_tag_search_dirty
    AFTER INSERT OR DELETE OR UPDATE OF topic_id, tag_id
    ON forum.topic_tag
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_forum_topic_child_search_dirty();

CREATE TRIGGER trg_forum_tag_renamed_dirty
    AFTER UPDATE OF name
    ON forum.tag
    FOR EACH ROW
    WHEN (OLD.name IS DISTINCT FROM NEW.name)
    EXECUTE FUNCTION system.trg_mark_forum_tag_renamed_dirty();

CREATE TRIGGER trg_forum_board_search_dirty
    AFTER UPDATE OF name, status, view_access
    ON forum.board
    FOR EACH ROW
    WHEN (OLD.name IS DISTINCT FROM NEW.name
       OR OLD.status IS DISTINCT FROM NEW.status
       OR OLD.view_access IS DISTINCT FROM NEW.view_access)
    EXECUTE FUNCTION system.trg_mark_forum_board_search_dirty();

-- 作者封禁/恢复或昵称/用户名修改同步触发器（忽略登录、令牌版本或头像变更）
CREATE TRIGGER trg_author_search_dirty_update
    AFTER UPDATE OF status, nickname, username
    ON identity.user_account
    FOR EACH ROW
    WHEN (OLD.status IS DISTINCT FROM NEW.status
       OR OLD.nickname IS DISTINCT FROM NEW.nickname
       OR OLD.username IS DISTINCT FROM NEW.username)
    EXECUTE FUNCTION system.trg_mark_author_search_dirty();

CREATE TRIGGER trg_author_search_dirty_delete
    AFTER DELETE
    ON identity.user_account
    FOR EACH ROW EXECUTE FUNCTION system.trg_mark_author_search_dirty();

-- =====================================================================
-- 2. 热路径复合/部分索引补齐与冗余索引清理
-- =====================================================================

-- 商城橱窗按最新上架排序（覆盖全部分类与指定分类浏览热路径）
CREATE INDEX idx_product_listed_latest
    ON commerce.product (listed_at DESC, id DESC)
    WHERE status = 'LISTED';

CREATE INDEX idx_product_category_listed_latest
    ON commerce.product (category_id, listed_at DESC, id DESC)
    WHERE status = 'LISTED';

-- 作品主楼层评论按最新与按最热分页部分索引（过滤海量楼中楼子回复）
CREATE INDEX idx_comment_root_latest
    ON interaction.comment (article_id, id DESC)
    WHERE parent_id IS NULL AND status = 'VISIBLE';

CREATE INDEX idx_comment_root_hot
    ON interaction.comment (article_id, like_count DESC, id DESC)
    WHERE parent_id IS NULL AND status = 'VISIBLE';

-- 个人访问令牌（PAT）后台定时过期清理索引
CREATE INDEX idx_personal_access_token_expiry
    ON identity.personal_access_token (expires_at, id);

-- 移除与 idx_user_account_nickname_lower_trgm 重复且零查询命中的大小写敏感 GIN 索引，降低用户更新写放大
DROP INDEX IF EXISTS identity.idx_user_account_nickname_trgm;

-- 可空操作人外键改为仅索引非空记录，与全库可空审计列索引口径对齐
DROP INDEX IF EXISTS content.idx_tag_alias_created_by;
CREATE INDEX idx_tag_alias_created_by
    ON content.tag_alias (created_by)
    WHERE created_by IS NOT NULL;

-- =====================================================================
-- 3. 第三范式（3NF）复合外键与级联引用完整性加固
-- =====================================================================

-- 3.1 个人访问令牌与父级登录会话强制绑定同一用户（消除跨用户错绑可能）
ALTER TABLE identity.auth_session
    ADD CONSTRAINT uq_auth_session_id_user UNIQUE (id, user_id);

ALTER TABLE identity.personal_access_token
    DROP CONSTRAINT personal_access_token_session_id_fkey,
    ADD CONSTRAINT fk_personal_access_token_session_user
        FOREIGN KEY (session_id, user_id) REFERENCES identity.auth_session (id, user_id) ON DELETE CASCADE;

-- 3.2 论坛投票明细通过复合外键 (option_id, poll_id) 严格约束选项归属同一投票（第三范式）并补齐级联删除
DELETE FROM forum.poll_vote v
WHERE NOT EXISTS (
    SELECT 1 FROM forum.poll_option o
    WHERE o.id = v.option_id AND o.poll_id = v.poll_id
);

ALTER TABLE forum.poll_option
    DROP CONSTRAINT poll_option_poll_id_fkey,
    ADD CONSTRAINT fk_forum_poll_option_poll
        FOREIGN KEY (poll_id) REFERENCES forum.poll (id) ON DELETE CASCADE,
    ADD CONSTRAINT uq_forum_poll_option_id_poll UNIQUE (id, poll_id);

DROP INDEX IF EXISTS forum.idx_forum_poll_vote_option;
CREATE INDEX idx_forum_poll_vote_option
    ON forum.poll_vote (option_id, poll_id);

ALTER TABLE forum.poll_vote
    DROP CONSTRAINT poll_vote_option_id_fkey,
    DROP CONSTRAINT poll_vote_poll_id_fkey,
    ADD CONSTRAINT fk_forum_poll_vote_option_poll
        FOREIGN KEY (option_id, poll_id) REFERENCES forum.poll_option (id, poll_id) ON DELETE CASCADE;

-- 3.3 论坛版块最后发帖引用补齐外键（帖子物理清理时自动置空）与非空部分索引
UPDATE forum.board b
SET last_topic_id = NULL
WHERE last_topic_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM forum.topic t WHERE t.id = b.last_topic_id);

CREATE INDEX idx_forum_board_last_topic
    ON forum.board (last_topic_id)
    WHERE last_topic_id IS NOT NULL;

ALTER TABLE forum.board
    ADD CONSTRAINT fk_forum_board_last_topic
        FOREIGN KEY (last_topic_id) REFERENCES forum.topic (id) ON DELETE SET NULL;

-- 3.4 商城附加支付/充值回执补齐级联删除与流水号非空白约束
ALTER TABLE commerce.additional_payment_receipt
    DROP CONSTRAINT additional_payment_receipt_payment_attempt_id_fkey,
    ADD CONSTRAINT fk_additional_payment_receipt_attempt
        FOREIGN KEY (payment_attempt_id) REFERENCES commerce.payment_attempt (id) ON DELETE CASCADE,
    ADD CONSTRAINT ck_additional_payment_receipt_trade_no
        CHECK (length(btrim(channel_trade_no)) > 0);

ALTER TABLE commerce.additional_recharge_receipt
    DROP CONSTRAINT additional_recharge_receipt_wallet_recharge_id_fkey,
    ADD CONSTRAINT fk_additional_recharge_receipt_recharge
        FOREIGN KEY (wallet_recharge_id) REFERENCES commerce.wallet_recharge (id) ON DELETE CASCADE,
    ADD CONSTRAINT ck_additional_recharge_receipt_trade_no
        CHECK (length(btrim(channel_trade_no)) > 0);

-- =====================================================================
-- 4. 开放 API 开发者种子文档措辞规范化（保持已发布 V153 迁移校验和不变）
-- =====================================================================
UPDATE content.document
SET body_html = replace(body_html, '独立阉割接口', '独立受限子集接口')
WHERE slug = 'open-api-overview'
  AND body_html LIKE '%独立阉割接口%';
