package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.adapter.out.sanitization.ContentBodyMarkup;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 小说作品的组成：literature_article 扩展行（字数与阅读时长汇总）与有序章节（稳定 id 原位更新）。
 *
 * <p>一部长篇动辄上百章，作者一次保存通常只改其中一两章，所以只写真正变了的行：
 * 顺序没变、标题没变、也没回传正文的章节一条语句都不发。沿用正文的章节换标题时，
 * 检索文本（「标题 + 换行 + 正文纯文本」）在 SQL 里替换开头的旧标题，不必把正文读回来重新解析。
 * 改了正文的章节连同插图整组重建；插图登记进媒体注册表由表上的触发器处理。</p>
 *
 * <p>调用方已在同一事务里锁住作品行（先更新作品再写组成），章节不会被并发改动。</p>
 */
final class JdbcLiteratureContentWriter {

    private final NamedParameterJdbcTemplate jdbc;

    JdbcLiteratureContentWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @param published 作品写入后已发布：章节的首次发布时间从这时算起 */
    void insert(long articleId, ContentArticleWriteModel.LiteratureWriteModel literature, boolean published) {
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (:articleId)", Map.of("articleId", articleId));
        List<ContentArticleWriteModel.LiteratureChapterWriteModel> toInsert = new ArrayList<>(literature.chapters().size());
        for (ContentArticleWriteModel.LiteratureChapterWriteModel chapter : literature.chapters()) {
            if (chapter.chapterId() != null) throw new BusinessException("创建小说时不能指定章节 ID");
            toInsert.add(chapter);
        }
        List<ImageRow> imageRows = new ArrayList<>();
        insertChapters(articleId, toInsert, imageRows);
        insertImageRows(imageRows);
        finish(articleId, published);
    }

    void replace(long articleId, ContentArticleWriteModel.LiteratureWriteModel literature, boolean published) {
        Map<Long, ExistingChapter> existing = jdbc.query(
                "SELECT id, position, title FROM content.literature_chapter WHERE article_id = :articleId",
                Map.of("articleId", articleId),
                (rs, row) -> new ExistingChapter(rs.getLong("id"), rs.getInt("position"), rs.getString("title"))
        ).stream().collect(Collectors.toMap(ExistingChapter::id, Function.identity()));
        Set<Long> retained = literature.chapters().stream()
                .map(ContentArticleWriteModel.LiteratureChapterWriteModel::chapterId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.LITERATURE_CHAPTER, articleId, existing.keySet(), retained,
                "提交了不属于当前作品的章节 ID");

        // 只挪要换位置的行：先整体挪到临时序号让出位置，再批量写回，避免中途撞上 (article_id, position) 唯一约束
        Set<Long> moving = literature.chapters().stream()
                .filter(chapter -> chapter.chapterId() != null
                        && existing.get(chapter.chapterId()).position() != chapter.position())
                .map(ContentArticleWriteModel.LiteratureChapterWriteModel::chapterId)
                .collect(Collectors.toSet());
        if (!moving.isEmpty()) {
            jdbc.update("""
                    UPDATE content.literature_chapter
                    SET position = position + :offset
                    WHERE article_id = :articleId AND id IN (:ids)
                    """, new MapSqlParameterSource().addValue("offset", JdbcChildRows.TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId).addValue("ids", moving));
        }

        List<ContentArticleWriteModel.LiteratureChapterWriteModel> toInsert = new ArrayList<>();
        List<ContentArticleWriteModel.LiteratureChapterWriteModel> toUpdate = new ArrayList<>();
        List<ContentArticleWriteModel.LiteratureChapterWriteModel> toRename = new ArrayList<>();
        for (ContentArticleWriteModel.LiteratureChapterWriteModel chapter : literature.chapters()) {
            Long chapterId = chapter.chapterId();
            if (chapterId == null) {
                toInsert.add(chapter);
            } else if (chapter.text() != null) {
                toUpdate.add(chapter);
            } else if (moving.contains(chapterId) || !existing.get(chapterId).title().equals(chapter.title())) {
                toRename.add(chapter);
            }
        }

        List<ImageRow> imageRows = new ArrayList<>();
        insertChapters(articleId, toInsert, imageRows);
        updateChapters(toUpdate, imageRows);
        renameChapters(toRename);
        insertImageRows(imageRows);
        finish(articleId, published);
    }

    /**
     * 审核员按章原位修订小说章节标题与正文：校验章节归属后批量更新正文与插图，并重算全书字数及阅读时长。
     */
    void updateReviewChapters(long articleId, List<ContentAdministrationPort.RevisedChapter> chapters) {
        if (chapters == null || chapters.isEmpty()) return;
        Set<Long> requestedIds = chapters.stream()
                .map(ContentAdministrationPort.RevisedChapter::chapterId)
                .collect(Collectors.toSet());
        List<Long> ownedIds = jdbc.query(
                "SELECT id FROM content.literature_chapter WHERE article_id = :articleId AND id IN (:chapterIds)",
                new MapSqlParameterSource().addValue("articleId", articleId).addValue("chapterIds", requestedIds),
                (rs, row) -> rs.getLong("id")
        );
        if (new HashSet<>(ownedIds).size() != requestedIds.size()) {
            throw new BusinessException("提交了不属于当前作品的章节 ID");
        }
        MapSqlParameterSource[] batch = new MapSqlParameterSource[chapters.size()];
        Map<Long, List<Long>> imagesByChapterId = new LinkedHashMap<>(chapters.size());
        for (int i = 0; i < chapters.size(); i++) {
            ContentAdministrationPort.RevisedChapter chapter = chapters.get(i);
            batch[i] = new MapSqlParameterSource()
                    .addValue("chapterId", chapter.chapterId())
                    .addValue("articleId", articleId)
                    .addValue("title", chapter.title())
                    .addValue("bodyHtml", chapter.sanitizedBodyHtml())
                    .addValue("searchText", buildSearchText(chapter.title(), chapter.sanitizedBodyHtml(), chapter.plainText()))
                    .addValue("wordCount", chapter.wordCount());
            imagesByChapterId.put(chapter.chapterId(), chapter.imageAssetIds());
        }
        requireAllUpdated(jdbc.batchUpdate("""
                UPDATE content.literature_chapter
                SET title = :title, body_html = :bodyHtml, search_text = :searchText,
                    word_count = :wordCount, updated_at = CURRENT_TIMESTAMP
                WHERE id = :chapterId AND article_id = :articleId
                """, batch), chapters.size());
        deleteChapterImages(requestedIds);
        List<ImageRow> imageRows = new ArrayList<>();
        for (Map.Entry<Long, List<Long>> entry : imagesByChapterId.entrySet()) {
            appendImageRows(imageRows, entry.getKey(), entry.getValue());
        }
        insertImageRows(imageRows);
        finish(articleId, false);
    }

    /**
     * 审核员移除小说中的指定违规章节：必须至少保留一章，删除后压缩剩余章节位置序号并重算全书字数与阅读时长。
     */
    void removeReviewChapters(long articleId, Set<Long> removedChapterIds) {
        if (removedChapterIds == null || removedChapterIds.isEmpty()) return;
        List<ExistingChapter> existing = jdbc.query(
                "SELECT id, position, title FROM content.literature_chapter WHERE article_id = :articleId ORDER BY position ASC, id ASC",
                Map.of("articleId", articleId),
                (rs, row) -> new ExistingChapter(rs.getLong("id"), rs.getInt("position"), rs.getString("title"))
        );
        Set<Long> existingIds = existing.stream().map(ExistingChapter::id).collect(Collectors.toSet());
        if (!existingIds.containsAll(removedChapterIds)) {
            throw new BusinessException("提交了不属于当前作品的章节 ID");
        }
        if (existing.size() - removedChapterIds.size() < 1) {
            throw new BusinessException("小说至少需要保留一个章节，如需整本下线请使用下架或删除");
        }
        jdbc.update("""
                DELETE FROM content.literature_chapter
                WHERE article_id = :articleId AND id IN (:removedIds)
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("removedIds", removedChapterIds));

        List<ExistingChapter> remaining = existing.stream()
                .filter(ch -> !removedChapterIds.contains(ch.id()))
                .toList();
        List<MapSqlParameterSource> reindexed = new ArrayList<>();
        Set<Long> movingIds = new HashSet<>();
        for (int targetPosition = 0; targetPosition < remaining.size(); targetPosition++) {
            ExistingChapter chapter = remaining.get(targetPosition);
            if (chapter.position() != targetPosition) {
                movingIds.add(chapter.id());
                reindexed.add(new MapSqlParameterSource()
                        .addValue("articleId", articleId)
                        .addValue("chapterId", chapter.id())
                        .addValue("position", targetPosition));
            }
        }
        if (!movingIds.isEmpty()) {
            jdbc.update("""
                    UPDATE content.literature_chapter
                    SET position = position + :offset
                    WHERE article_id = :articleId AND id IN (:ids)
                    """, new MapSqlParameterSource()
                    .addValue("offset", JdbcChildRows.TEMPORARY_POSITION_OFFSET)
                    .addValue("articleId", articleId)
                    .addValue("ids", movingIds));
            jdbc.batchUpdate("""
                    UPDATE content.literature_chapter
                    SET position = :position
                    WHERE id = :chapterId AND article_id = :articleId
                    """, reindexed.toArray(MapSqlParameterSource[]::new));
        }
        finish(articleId, false);
    }

    private void insertChapters(
            long articleId,
            List<ContentArticleWriteModel.LiteratureChapterWriteModel> chapters,
            List<ImageRow> imageRows
    ) {
        if (chapters.isEmpty()) return;
        int count = chapters.size();
        Integer[] positions = new Integer[count];
        String[] titles = new String[count];
        String[] bodyHtmls = new String[count];
        String[] searchTexts = new String[count];
        Integer[] wordCounts = new Integer[count];
        for (int i = 0; i < count; i++) {
            ContentArticleWriteModel.LiteratureChapterWriteModel chapter = chapters.get(i);
            ContentArticleWriteModel.ChapterText text = chapter.text();
            positions[i] = chapter.position();
            titles[i] = chapter.title();
            bodyHtmls[i] = text.sanitizedBodyHtml();
            searchTexts[i] = buildSearchText(chapter.title(), text.sanitizedBodyHtml(), text.plainText());
            wordCounts[i] = text.wordCount();
        }
        List<Long> generatedIds = jdbc.query("""
                INSERT INTO content.literature_chapter (article_id, position, title, body_html, search_text, word_count)
                SELECT :articleId, u.position, u.title, u.body_html, u.search_text, u.word_count
                FROM unnest(:positions, :titles, :bodyHtmls, :searchTexts, :wordCounts)
                    WITH ORDINALITY AS u(position, title, body_html, search_text, word_count, ord)
                ORDER BY u.ord
                RETURNING id
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("positions", new SqlArrayValue("int4", positions))
                .addValue("titles", new SqlArrayValue("text", titles))
                .addValue("bodyHtmls", new SqlArrayValue("text", bodyHtmls))
                .addValue("searchTexts", new SqlArrayValue("text", searchTexts))
                .addValue("wordCounts", new SqlArrayValue("int4", wordCounts)),
                (rs, row) -> rs.getLong("id"));
        if (generatedIds.size() != count) {
            throw new IllegalStateException("PostgreSQL did not return all created chapter IDs");
        }
        for (int i = 0; i < count; i++) {
            appendImageRows(imageRows, generatedIds.get(i), chapters.get(i).text().imageAssetIds());
        }
    }

    private void updateChapters(
            List<ContentArticleWriteModel.LiteratureChapterWriteModel> chapters,
            List<ImageRow> imageRows
    ) {
        if (chapters.isEmpty()) return;
        MapSqlParameterSource[] batch = new MapSqlParameterSource[chapters.size()];
        List<Long> updatedChapterIds = new ArrayList<>(chapters.size());
        for (int i = 0; i < chapters.size(); i++) {
            ContentArticleWriteModel.LiteratureChapterWriteModel chapter = chapters.get(i);
            long chapterId = chapter.chapterId();
            batch[i] = textParameters(chapter).addValue("chapterId", chapterId);
            updatedChapterIds.add(chapterId);
            appendImageRows(imageRows, chapterId, chapter.text().imageAssetIds());
        }
        requireAllUpdated(jdbc.batchUpdate("""
                UPDATE content.literature_chapter
                SET position = :position, title = :title, body_html = :bodyHtml, search_text = :searchText,
                    word_count = :wordCount, updated_at = CURRENT_TIMESTAMP
                WHERE id = :chapterId
                """, batch), chapters.size());
        deleteChapterImages(updatedChapterIds);
    }

    /** 沿用正文：只换顺序与标题。检索文本开头不是旧标题（绕过应用写入的数据）就原样保留，它可以重建 */
    private void renameChapters(List<ContentArticleWriteModel.LiteratureChapterWriteModel> chapters) {
        if (chapters.isEmpty()) return;
        MapSqlParameterSource[] batch = new MapSqlParameterSource[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            ContentArticleWriteModel.LiteratureChapterWriteModel chapter = chapters.get(i);
            batch[i] = new MapSqlParameterSource()
                    .addValue("chapterId", chapter.chapterId())
                    .addValue("position", chapter.position())
                    .addValue("title", chapter.title());
        }
        requireAllUpdated(jdbc.batchUpdate("""
                UPDATE content.literature_chapter
                SET position = :position, title = :title,
                    search_text = CASE WHEN starts_with(search_text, title)
                        THEN CAST(:title AS text) || substr(search_text, length(title) + 1) ELSE search_text END,
                    updated_at = CASE WHEN title = :title THEN updated_at ELSE CURRENT_TIMESTAMP END
                WHERE id = :chapterId
                """, batch), chapters.size());
    }

    /**
     * 作品发布着就给还没有首次发布时间的章节记上；再按全部章节汇总作品的字数与阅读时长（500 字/分钟向上取整）。
     * 汇总没变不发 UPDATE：literature_article 上的缓存触发器是语句级的，空更新也会推进缓存版本。
     */
    private void finish(long articleId, boolean published) {
        if (published) {
            jdbc.update("""
                    UPDATE content.literature_chapter SET published_at = CURRENT_TIMESTAMP
                    WHERE article_id = :articleId AND published_at IS NULL
                    """, Map.of("articleId", articleId));
        }
        jdbc.update("""
                UPDATE content.literature_article literature
                SET word_count = totals.words, reading_minutes = ceil(totals.words / 500.0)::integer
                FROM (
                    SELECT COALESCE(sum(word_count), 0)::integer AS words
                    FROM content.literature_chapter WHERE article_id = :articleId
                ) totals
                WHERE literature.article_id = :articleId
                  AND (literature.word_count, literature.reading_minutes)
                      IS DISTINCT FROM (totals.words, ceil(totals.words / 500.0)::integer)
                """, Map.of("articleId", articleId));
    }

    private void deleteChapterImages(Collection<Long> chapterIds) {
        if (chapterIds.isEmpty()) return;
        jdbc.update("DELETE FROM content.literature_chapter_image WHERE chapter_id IN (:chapterIds)",
                new MapSqlParameterSource().addValue("chapterIds", chapterIds));
    }

    private void insertImageRows(List<ImageRow> imageRows) {
        if (imageRows.isEmpty()) return;
        MapSqlParameterSource[] rows = new MapSqlParameterSource[imageRows.size()];
        for (int i = 0; i < imageRows.size(); i++) {
            ImageRow row = imageRows.get(i);
            rows[i] = new MapSqlParameterSource()
                    .addValue("chapterId", row.chapterId())
                    .addValue("assetId", row.assetId())
                    .addValue("position", row.position());
        }
        jdbc.batchUpdate("""
                INSERT INTO content.literature_chapter_image (chapter_id, asset_id, position)
                VALUES (:chapterId, :assetId, :position)
                """, rows);
    }

    /** @param assetIds 正文里的本站插图，按首次出现的顺序、已去重 */
    private static void appendImageRows(List<ImageRow> target, long chapterId, List<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) return;
        for (int position = 0; position < assetIds.size(); position++) {
            target.add(new ImageRow(chapterId, assetIds.get(position), position));
        }
    }

    private static MapSqlParameterSource textParameters(ContentArticleWriteModel.LiteratureChapterWriteModel chapter) {
        ContentArticleWriteModel.ChapterText text = chapter.text();
        return new MapSqlParameterSource()
                .addValue("position", chapter.position())
                .addValue("title", chapter.title())
                .addValue("bodyHtml", text.sanitizedBodyHtml())
                .addValue("searchText", buildSearchText(chapter.title(), text.sanitizedBodyHtml(), text.plainText()))
                .addValue("wordCount", text.wordCount());
    }

    private static String buildSearchText(String title, String sanitizedBodyHtml, String plainText) {
        String publicBodyText = sanitizedBodyHtml.contains("data-hide")
                ? ContentBodyMarkup.publicText(sanitizedBodyHtml)
                : plainText;
        return title + "\n" + publicBodyText;
    }

    private static void requireAllUpdated(int[] counts, int expected) {
        if (counts.length != expected) throw new BusinessException(409, "小说章节在编辑期间已发生变化");
        for (int updated : counts) {
            if (updated != 1) throw new BusinessException(409, "小说章节在编辑期间已发生变化");
        }
    }

    private record ExistingChapter(long id, int position, String title) { }

    private record ImageRow(long chapterId, long assetId, int position) { }
}
