-- ============================================================================
-- V81：小说章节并入作品编辑；作品发布后的修改走修订稿
-- ============================================================================
-- V80 让章节各自保存、提交、审核，一部 10 章的新小说要审 11 次，已发布的作品在创作中心也改不了。现在改成：
--   · 章节是作品的一部分，随作品一起保存、提交、审核——一次提交就是一次审核。
--   · 五类作品发布后都能再编辑：改动存进作品的修订稿（content.article_revision），线上版本不动，
--     修订稿审核通过才替换线上内容；站点关闭了发布前审核时，提交即替换。
--
-- 章节表只剩内容：顺序、标题、正文、检索文本、字数、首次发布时间。状态、退回原因、幂等键、版本号随按章审核一起去掉，
-- 作品的版本号守住整部作品（章节只在作品的写入里改）。章节插图随章节正文登记进媒体注册表，是否对读者可见由作品决定。
-- 作品的字数与阅读时长改由写入方在同一事务里按全部章节汇总，不再用逐行触发器。
--
-- V80 只进过开发库；开发库里的章节全部已发布，也没有章节修改稿。万一有别的库存着「作品已发布、章节还没发布」的内容，
-- 这里直接中止：那是作者还没送审的稿子，并入作品会让它不经审核就公开，丢掉又会丢稿，只能先在旧版里处理完。
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM content.literature_chapter_revision)
        OR EXISTS (
            SELECT 1
            FROM content.literature_chapter chapter
            JOIN content.article article ON article.id = chapter.article_id
            WHERE article.status = 'PUBLISHED' AND chapter.status <> 'PUBLISHED'
        ) THEN
        RAISE EXCEPTION 'V81：已发布的小说里还有未发布的章节或章节修改稿，请先在旧版里发布或删除它们再升级';
    END IF;
END;
$$;

-- ---------------------------------------------------------------------------
-- 章节：去掉按章审核
-- ---------------------------------------------------------------------------
DROP TABLE content.literature_chapter_revision;

DROP TRIGGER literature_chapter_cache_revision_insert ON content.literature_chapter;
DROP TRIGGER literature_chapter_cache_revision_update ON content.literature_chapter;
DROP TRIGGER literature_chapter_cache_revision_delete ON content.literature_chapter;
DROP TRIGGER trg_literature_chapter_media_status ON content.literature_chapter;
DROP FUNCTION content.sync_literature_chapter_media_status();
DROP TRIGGER trg_literature_chapter_totals ON content.literature_chapter;
DROP FUNCTION content.refresh_literature_totals();

DROP INDEX content.uk_literature_chapter_idempotency;
DROP INDEX content.idx_literature_chapter_review_queue;
DROP INDEX content.idx_literature_chapter_search_trgm;

-- 从没发布过的作品，它的章节也不算发布过（V80 里章节可以先于作品通过审核）
UPDATE content.literature_chapter chapter
SET published_at = NULL
FROM content.article article
WHERE article.id = chapter.article_id AND article.published_at IS NULL AND chapter.published_at IS NOT NULL;

ALTER TABLE content.literature_chapter
    DROP CONSTRAINT ck_literature_chapter_status,
    DROP CONSTRAINT ck_literature_chapter_publish_time,
    DROP CONSTRAINT ck_literature_chapter_rejection,
    DROP COLUMN status,
    DROP COLUMN rejection_reason,
    DROP COLUMN idempotency_key,
    DROP COLUMN version;

COMMENT ON COLUMN content.literature_chapter.search_text IS
    '可重建的检索投影：章节标题 + 换行 + 正文纯文本，随标题、正文在同一条写入里重算';
COMMENT ON COLUMN content.literature_chapter.published_at IS
    '这一章首次对读者可见的时间：作品发布时已有的章节取发布时间，之后加进来的章节取所在修订稿生效的时间';

-- 站内搜索命中章节正文时映射回作品，作品是否可见由检索语句按作品判定
CREATE INDEX idx_literature_chapter_search_trgm ON content.literature_chapter USING gin (search_text gin_trgm_ops);

-- 作品详情（会进缓存）里带着目录，章节的任何改动都推进详情与列表缓存，与其它品类的子表一致
CREATE TRIGGER content_cache_revision
    AFTER INSERT OR UPDATE OR DELETE ON content.literature_chapter
    FOR EACH STATEMENT EXECUTE FUNCTION system.advance_cache_revision('content-article', 'content-feed');

-- 章节插图一律登记进媒体注册表（记作作品的 BODY_IMAGE）：读者能否取到由注册表上的作品可见性决定，
-- 与图集图片、分集海报同一套规则。修订稿里新加的插图不在章节表里，修订稿生效前读者取不到。
CREATE OR REPLACE FUNCTION content.sync_media_literature_chapter_image() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'LITERATURE_CHAPTER_IMAGE' AND source_id = OLD.chapter_id AND asset_id = OLD.asset_id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (article_id, asset_id, role, source_kind, source_id, position)
        SELECT chapter.article_id, NEW.asset_id, 'BODY_IMAGE', 'LITERATURE_CHAPTER_IMAGE', NEW.chapter_id, NEW.position
        FROM content.literature_chapter chapter
        WHERE chapter.id = NEW.chapter_id;
    END IF;
    RETURN NULL;
END;
$$;

-- V80 只登记了已发布章节的插图，补上草稿作品里章节的插图
INSERT INTO content.article_media (article_id, asset_id, role, source_kind, source_id, position)
SELECT chapter.article_id, image.asset_id, 'BODY_IMAGE', 'LITERATURE_CHAPTER_IMAGE', image.chapter_id, image.position
FROM content.literature_chapter_image image
JOIN content.literature_chapter chapter ON chapter.id = image.chapter_id
ON CONFLICT DO NOTHING;

-- 作品字数与阅读时长按全部章节重算（500 字/分钟，向上取整）；开发库章节全部已发布，结果与原来一致
UPDATE content.literature_article literature
SET word_count = totals.words, reading_minutes = ceil(totals.words / 500.0)::integer
FROM (
    SELECT article.article_id, COALESCE(sum(chapter.word_count), 0)::integer AS words
    FROM content.literature_article article
    LEFT JOIN content.literature_chapter chapter ON chapter.article_id = article.article_id
    GROUP BY article.article_id
) totals
WHERE totals.article_id = literature.article_id
  AND (literature.word_count, literature.reading_minutes)
      IS DISTINCT FROM (totals.words, ceil(totals.words / 500.0)::integer);

-- ---------------------------------------------------------------------------
-- 修订稿：已发布作品的待定改动
-- ---------------------------------------------------------------------------
-- 一部作品至多一份修订稿。content 是作者这次写入的完整作品（与创建、编辑作品时提交的写入命令同一结构，富文本已净化），
-- 审核通过时照常过一遍写入校验再落到作品上——期间资产被隔离、子分类停用，都会在这时拦下来。
-- 小说章节在里面按目录顺序排列，正文为空表示沿用线上这一章的正文：编辑器按需加载正文，没打开过的章节不回传。
-- 修订稿引用的资产不在媒体注册表里，读者取不到；作者与审核员按资产归属与角色另行放行。
-- 修订稿只在作品已发布时产生；作品被下架退回后，作者下一次保存把它并回作品本身。
-- 修订稿的每次改动都推进作品的版本号：作者的编辑器与审核员的操作都按这一个版本号判断有没有人抢先改过。
CREATE TABLE content.article_revision (
    article_id bigint PRIMARY KEY REFERENCES content.article (id) ON DELETE CASCADE,
    status varchar(24) NOT NULL,
    content jsonb NOT NULL,
    rejection_reason varchar(500),
    -- 进入审核队列的时间，队列按它先来先审
    submitted_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- 修订稿没有「已发布」：通过就替换线上内容，修订稿随之删除
    CONSTRAINT ck_article_revision_status CHECK (status IN ('DRAFT', 'IN_REVIEW', 'REJECTED')),
    CONSTRAINT ck_article_revision_rejection CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL)),
    CONSTRAINT ck_article_revision_submitted CHECK (status <> 'IN_REVIEW' OR submitted_at IS NOT NULL),
    CONSTRAINT ck_article_revision_content CHECK (jsonb_typeof(content) = 'object')
);

CREATE INDEX idx_article_revision_review_queue ON content.article_revision (submitted_at, article_id)
    WHERE status = 'IN_REVIEW';

-- ---------------------------------------------------------------------------
-- 审核记录
-- ---------------------------------------------------------------------------
-- target 区分审核的是作品本身（首次送审、下架、删除、审核员修订）还是已发布作品的修订稿。
-- 新增两种动作：TAKE_DOWN 下架退回（已发布 → 已驳回，作者改完可重新送审），DELETE 删除（附原因通知作者）。
-- V80 的章节审核记录并进作品的记录，章节标题记进内部说明，历史仍看得懂。
ALTER TABLE content.article_review_event
    DROP CONSTRAINT ck_article_review_event_chapter,
    DROP CONSTRAINT ck_article_review_event_target,
    DROP CONSTRAINT ck_article_review_event_action;
DROP INDEX content.idx_article_review_event_chapter;

UPDATE content.article_review_event
SET internal_note = left(concat_ws(E'\n', internal_note, '按章审核（旧版）：' || chapter_title), 1000),
    target = 'ARTICLE'
WHERE target <> 'ARTICLE';

ALTER TABLE content.article_review_event
    DROP COLUMN chapter_id,
    DROP COLUMN chapter_title,
    ADD CONSTRAINT ck_article_review_event_target CHECK (target IN ('ARTICLE', 'REVISION')),
    ADD CONSTRAINT ck_article_review_event_action CHECK (action IN ('APPROVE', 'REJECT', 'REVISE', 'TAKE_DOWN', 'DELETE'));
