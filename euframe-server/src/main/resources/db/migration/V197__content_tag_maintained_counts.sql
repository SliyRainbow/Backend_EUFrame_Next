-- V197: 在 content.tag 上维护同步计数器 usage_count 与 alias_count，并建立复合排序索引。
--
-- 解决 JdbcContentTagAdapter.FIND_ALL / find / loadCandidatePool 每次分页查询都对
-- content.article_tag 与 content.tag_alias 执行全表 GROUP BY 聚合与排序的问题：
-- 1) 在 content.tag 上新增非负整数列 usage_count、alias_count，并回填存量数据；
-- 2) 建立复合索引 idx_content_tag_usage_id (usage_count DESC, id ASC)，支持按用量降序、
--    ID 升序的索引扫描直接分页；
-- 3) 通过 content.article_tag 与 content.tag_alias 的同步触发器在同事务内维护两项计数，
--    UPDATE 跨标签变更时严格按 content.tag.id 升序加锁以防死锁（对齐 V184 模式）。

ALTER TABLE content.tag
    ADD COLUMN IF NOT EXISTS usage_count integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS alias_count integer NOT NULL DEFAULT 0;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_content_tag_usage_count'
          AND conrelid = 'content.tag'::regclass
    ) THEN
        ALTER TABLE content.tag
            ADD CONSTRAINT ck_content_tag_usage_count CHECK (usage_count >= 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_content_tag_alias_count'
          AND conrelid = 'content.tag'::regclass
    ) THEN
        ALTER TABLE content.tag
            ADD CONSTRAINT ck_content_tag_alias_count CHECK (alias_count >= 0);
    END IF;
END $$;

-- 回填既有标签的作品用量与同义词数量（按 id 升序更新）。
UPDATE content.tag t
SET usage_count = counts.usage_cnt,
    alias_count = counts.alias_cnt
FROM (
    SELECT t2.id,
           COALESCE(u.cnt, 0) AS usage_cnt,
           COALESCE(a.cnt, 0) AS alias_cnt
    FROM content.tag t2
    LEFT JOIN (
        SELECT tag_id, COUNT(*)::integer AS cnt
        FROM content.article_tag
        GROUP BY tag_id
    ) u ON u.tag_id = t2.id
    LEFT JOIN (
        SELECT canonical_tag_id, COUNT(*)::integer AS cnt
        FROM content.tag_alias
        GROUP BY canonical_tag_id
    ) a ON a.canonical_tag_id = t2.id
    ORDER BY t2.id
) counts
WHERE t.id = counts.id
  AND (t.usage_count <> counts.usage_cnt
       OR t.alias_count <> counts.alias_cnt);

CREATE INDEX IF NOT EXISTS idx_content_tag_usage_id
    ON content.tag (usage_count DESC, id ASC);

-- 作品标签增删改时同步维护 content.tag.usage_count；UPDATE 变更 tag_id 时按 id 升序加锁防死锁。
CREATE OR REPLACE FUNCTION content.trg_sync_tag_usage_count()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        UPDATE content.tag
        SET usage_count = usage_count + 1
        WHERE id = NEW.tag_id;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        UPDATE content.tag
        SET usage_count = GREATEST(0, usage_count - 1)
        WHERE id = OLD.tag_id;
        RETURN NULL;
    END IF;

    IF OLD.tag_id IS DISTINCT FROM NEW.tag_id THEN
        IF OLD.tag_id < NEW.tag_id THEN
            UPDATE content.tag
            SET usage_count = GREATEST(0, usage_count - 1)
            WHERE id = OLD.tag_id;
            UPDATE content.tag
            SET usage_count = usage_count + 1
            WHERE id = NEW.tag_id;
        ELSE
            UPDATE content.tag
            SET usage_count = usage_count + 1
            WHERE id = NEW.tag_id;
            UPDATE content.tag
            SET usage_count = GREATEST(0, usage_count - 1)
            WHERE id = OLD.tag_id;
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_article_tag_sync_tag_usage_count ON content.article_tag;
CREATE TRIGGER trg_article_tag_sync_tag_usage_count
    AFTER INSERT OR UPDATE OR DELETE ON content.article_tag
    FOR EACH ROW
    EXECUTE FUNCTION content.trg_sync_tag_usage_count();

-- 标签同义词增删改时同步维护规范标签的 content.tag.alias_count；
-- UPDATE 变更 canonical_tag_id 时按 id 升序加锁防死锁。
CREATE OR REPLACE FUNCTION content.trg_sync_tag_alias_count()
    RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        UPDATE content.tag
        SET alias_count = alias_count + 1
        WHERE id = NEW.canonical_tag_id;
        RETURN NULL;
    END IF;

    IF TG_OP = 'DELETE' THEN
        UPDATE content.tag
        SET alias_count = GREATEST(0, alias_count - 1)
        WHERE id = OLD.canonical_tag_id;
        RETURN NULL;
    END IF;

    IF OLD.canonical_tag_id IS DISTINCT FROM NEW.canonical_tag_id THEN
        IF OLD.canonical_tag_id < NEW.canonical_tag_id THEN
            UPDATE content.tag
            SET alias_count = GREATEST(0, alias_count - 1)
            WHERE id = OLD.canonical_tag_id;
            UPDATE content.tag
            SET alias_count = alias_count + 1
            WHERE id = NEW.canonical_tag_id;
        ELSE
            UPDATE content.tag
            SET alias_count = alias_count + 1
            WHERE id = NEW.canonical_tag_id;
            UPDATE content.tag
            SET alias_count = GREATEST(0, alias_count - 1)
            WHERE id = OLD.canonical_tag_id;
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_tag_alias_sync_tag_alias_count ON content.tag_alias;
CREATE TRIGGER trg_tag_alias_sync_tag_alias_count
    AFTER INSERT OR UPDATE OR DELETE ON content.tag_alias
    FOR EACH ROW
    EXECUTE FUNCTION content.trg_sync_tag_alias_count();
