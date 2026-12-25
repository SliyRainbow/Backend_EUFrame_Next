-- 归并早期按单篇投稿导入的多章小说遗留章节（62 篇 UNLISTED 单章记录 -> 4 部正式合集作品）：
--   1. #716《地铁小马国：新曙光》（归并同作者 42 篇单章遗留稿）
--   2. #727《【普通翻译组】辐射小马国：英雄》（归并同作者 5 篇单章遗留稿）
--   3. #784《【长篇/翻译】机械甜贝儿（Thunder Struck）》（先将缺失的第 14 章 #806 补入合集末尾，再归并 14 篇单章遗留稿）
--   4. #817《【手写MLP同人】萍琪的荒谬派对》（归并同作者 #818 单章遗留稿）
-- 迁移全程在事务内执行且保持幂等：仅当合集母本与未软删除的 UNLISTED 单章遗留稿同时存在时触发，
-- 空库集成测试与已执行环境均可零副作用安全通过。

CREATE TEMP TABLE legacy_literature_split_map (
    duplicate_id BIGINT PRIMARY KEY,
    parent_id    BIGINT NOT NULL
) ON COMMIT DROP;

INSERT INTO legacy_literature_split_map (duplicate_id, parent_id)
SELECT mapped.duplicate_id, mapped.parent_id
FROM (
    SELECT a.id AS duplicate_id,
           CASE
               WHEN a.author_id = 2428 AND a.title LIKE '地铁小马国：新曙光%' AND a.id <> 716 THEN 716::bigint
               WHEN a.author_id = 2456 AND a.title LIKE '【普通翻译组】辐射小马国：英雄%' AND a.id <> 727 THEN 727::bigint
               WHEN a.author_id = 2176 AND a.title LIKE '【长篇/翻译】机械甜贝儿%' AND a.id <> 784 THEN 784::bigint
               WHEN a.id = 818 AND a.author_id = 2724 THEN 817::bigint
           END AS parent_id
    FROM content.article a
    WHERE a.article_type = 'LITERATURE'
      AND a.visibility = 'UNLISTED'
      AND a.deleted_at IS NULL
      AND (SELECT COUNT(*) FROM content.literature_chapter lc WHERE lc.article_id = a.id) = 1
) mapped
WHERE mapped.parent_id IS NOT NULL
  AND EXISTS (
      SELECT 1
      FROM content.article p
      WHERE p.id = mapped.parent_id
        AND p.article_type = 'LITERATURE'
        AND p.deleted_at IS NULL
  );

-- 1. 将 #806《第十三点五章：关于作者MerlosTheMad断更》补入 #784《机械甜贝儿》合集末尾（含插图关联），并重算全书字数与阅读时长
WITH source_chapter AS (
    SELECT lc.id AS source_chapter_id,
           '第十三点五章：关于作者MerlosTheMad断更'::varchar AS cleaned_title,
           lc.body_html,
           CASE
               WHEN starts_with(lc.search_text, lc.title)
                   THEN '第十三点五章：关于作者MerlosTheMad断更' || substr(lc.search_text, length(lc.title) + 1)
               ELSE '第十三点五章：关于作者MerlosTheMad断更' || E'\n' || lc.search_text
           END AS cleaned_search_text,
           lc.word_count,
           COALESCE(lc.published_at, a.published_at, CURRENT_TIMESTAMP) AS chapter_published_at,
           lc.created_at
    FROM legacy_literature_split_map m
    JOIN content.article a ON a.id = m.duplicate_id
    JOIN content.literature_chapter lc ON lc.article_id = a.id
    WHERE m.duplicate_id = 806
      AND m.parent_id = 784
      AND EXISTS (SELECT 1 FROM content.literature_article la WHERE la.article_id = 784)
      AND NOT EXISTS (
          SELECT 1
          FROM content.literature_chapter existing
          WHERE existing.article_id = 784
            AND existing.title LIKE '%第十三点五章%'
      )
    ORDER BY lc.position ASC, lc.id ASC
    LIMIT 1
),
inserted_chapter AS (
    INSERT INTO content.literature_chapter (
        article_id, position, title, body_html, search_text, word_count, published_at, created_at, updated_at
    )
    SELECT 784,
           COALESCE((SELECT MAX(c.position) + 1 FROM content.literature_chapter c WHERE c.article_id = 784), 0),
           sc.cleaned_title,
           sc.body_html,
           sc.cleaned_search_text,
           sc.word_count,
           sc.chapter_published_at,
           sc.created_at,
           CURRENT_TIMESTAMP
    FROM source_chapter sc
    RETURNING id
)
INSERT INTO content.literature_chapter_image (chapter_id, asset_id, position)
SELECT ic.id, img.asset_id, img.position
FROM inserted_chapter ic
CROSS JOIN source_chapter sc
JOIN content.literature_chapter_image img ON img.chapter_id = sc.source_chapter_id
ON CONFLICT DO NOTHING;

UPDATE content.literature_article la
SET word_count = totals.words,
    reading_minutes = ceil(totals.words / 500.0)::integer
FROM (
    SELECT COALESCE(SUM(word_count), 0)::integer AS words
    FROM content.literature_chapter
    WHERE article_id = 784
) totals
WHERE la.article_id = 784
  AND EXISTS (SELECT 1 FROM legacy_literature_split_map m WHERE m.parent_id = 784)
  AND (la.word_count, la.reading_minutes) IS DISTINCT FROM (totals.words, ceil(totals.words / 500.0)::integer);

-- 2. 迁移历史评论至母本（严格遵循 trg_comment_two_level_thread 两级线程触发器约束：先迁顶层主评，再迁二级回复）
UPDATE interaction.comment c
SET article_id = m.parent_id
FROM legacy_literature_split_map m
WHERE c.article_id = m.duplicate_id
  AND c.parent_id IS NULL;

UPDATE interaction.comment c
SET article_id = m.parent_id
FROM legacy_literature_split_map m
WHERE c.article_id = m.duplicate_id
  AND c.parent_id IS NOT NULL;

-- 3. 去重合并点赞与互动表态（同一用户在子章与母本重复表态时保留最早一条，不重复计赞）
INSERT INTO interaction.article_reaction (article_id, user_id, reaction_type, created_at)
SELECT DISTINCT ON (m.parent_id, r.user_id, r.reaction_type)
       m.parent_id,
       r.user_id,
       r.reaction_type,
       r.created_at
FROM interaction.article_reaction r
JOIN legacy_literature_split_map m ON m.duplicate_id = r.article_id
ORDER BY m.parent_id, r.user_id, r.reaction_type, r.created_at ASC
ON CONFLICT (article_id, user_id, reaction_type) DO NOTHING;

DELETE FROM interaction.article_reaction r
USING legacy_literature_split_map m
WHERE r.article_id = m.duplicate_id;

-- 4. 去重合并用户收藏夹条目（同一收藏夹内若已收母本则自动跳过，否则指向母本）
INSERT INTO collection.collection_article (collection_id, article_id, added_by, note, position, created_at)
SELECT DISTINCT ON (ca.collection_id, m.parent_id)
       ca.collection_id,
       m.parent_id,
       ca.added_by,
       ca.note,
       ca.position,
       ca.created_at
FROM collection.collection_article ca
JOIN legacy_literature_split_map m ON m.duplicate_id = ca.article_id
ORDER BY ca.collection_id, m.parent_id, ca.created_at ASC
ON CONFLICT (collection_id, article_id) DO NOTHING;

DELETE FROM collection.collection_article ca
USING legacy_literature_split_map m
WHERE ca.article_id = m.duplicate_id;

-- 5. 累加单章历史浏览量至母本，并按权威明细表重算母本的点赞数、可见评论数与收藏数
INSERT INTO content.article_stat (article_id, view_count, like_count, comment_count, favorite_count, updated_at)
SELECT p.parent_id, 0, 0, 0, 0, CURRENT_TIMESTAMP
FROM (SELECT DISTINCT parent_id FROM legacy_literature_split_map) p
ON CONFLICT (article_id) DO NOTHING;

WITH view_deltas AS (
    SELECT m.parent_id,
           COALESCE(SUM(s.view_count), 0)::bigint AS added_views
    FROM legacy_literature_split_map m
    LEFT JOIN content.article_stat s ON s.article_id = m.duplicate_id
    GROUP BY m.parent_id
)
UPDATE content.article_stat target
SET view_count = target.view_count + vd.added_views,
    like_count = (
        SELECT COUNT(*)
        FROM interaction.article_reaction r
        WHERE r.article_id = vd.parent_id
          AND r.reaction_type = 'LIKE'
    ),
    comment_count = (
        SELECT COUNT(*)
        FROM interaction.comment c
        WHERE c.article_id = vd.parent_id
          AND c.status = 'VISIBLE'
    ),
    favorite_count = (
        SELECT COUNT(*)
        FROM collection.collection_article ca
        WHERE ca.article_id = vd.parent_id
    ),
    updated_at = CURRENT_TIMESTAMP
FROM view_deltas vd
WHERE target.article_id = vd.parent_id;

UPDATE content.article_stat dup_stat
SET like_count = 0,
    comment_count = 0,
    favorite_count = 0,
    updated_at = CURRENT_TIMESTAMP
FROM legacy_literature_split_map m
WHERE dup_stat.article_id = m.duplicate_id;

-- 6. 软删除并归档 62 篇单章遗留记录（触发 trg_article_search_dirty 自动从 Meilisearch 检索索引下线）
UPDATE content.article a
SET deleted_at = CURRENT_TIMESTAMP,
    status = 'ARCHIVED',
    visibility = 'PRIVATE',
    updated_at = CURRENT_TIMESTAMP
FROM legacy_literature_split_map m
WHERE a.id = m.duplicate_id
  AND a.deleted_at IS NULL;
