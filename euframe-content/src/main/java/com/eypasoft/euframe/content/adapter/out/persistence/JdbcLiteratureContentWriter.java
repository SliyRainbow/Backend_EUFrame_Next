package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.adapter.out.sanitization.ContentBodyMarkup;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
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
        for (ContentArticleWriteModel.LiteratureChapterWriteModel chapter : literature.chapters()) {
            if (chapter.chapterId() != null) throw new BusinessException("创建小说时不能指定章节 ID");
            insertChapter(articleId, chapter);
        }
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

        // 只挪要换位置的行：先整体挪到临时序号让出位置，再逐行写回，避免中途撞上 (article_id, position) 唯一约束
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

        for (ContentArticleWriteModel.LiteratureChapterWriteModel chapter : literature.chapters()) {
            Long chapterId = chapter.chapterId();
            if (chapterId == null) {
                insertChapter(articleId, chapter);
            } else if (chapter.text() != null) {
                updateChapter(chapterId, chapter);
            } else if (moving.contains(chapterId) || !existing.get(chapterId).title().equals(chapter.title())) {
                renameChapter(chapterId, chapter);
            }
        }
        finish(articleId, published);
    }

    /**
     * 审核员按章原位修订小说章节标题与正文：校验章节归属后逐章更新正文与插图，并重算全书字数及阅读时长。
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
        for (ContentAdministrationPort.RevisedChapter chapter : chapters) {
            String publicBodyText = chapter.sanitizedBodyHtml().contains("data-hide")
                    ? ContentBodyMarkup.publicText(chapter.sanitizedBodyHtml())
                    : chapter.plainText();
            MapSqlParameterSource parameters = new MapSqlParameterSource()
                    .addValue("chapterId", chapter.chapterId())
                    .addValue("articleId", articleId)
                    .addValue("title", chapter.title())
                    .addValue("bodyHtml", chapter.sanitizedBodyHtml())
                    .addValue("searchText", chapter.title() + "\n" + publicBodyText)
                    .addValue("wordCount", chapter.wordCount());
            requireUpdated(jdbc.update("""
                    UPDATE content.literature_chapter
                    SET title = :title, body_html = :bodyHtml, search_text = :searchText,
                        word_count = :wordCount, updated_at = CURRENT_TIMESTAMP
                    WHERE id = :chapterId AND article_id = :articleId
                    """, parameters));
            jdbc.update("DELETE FROM content.literature_chapter_image WHERE chapter_id = :chapterId",
                    Map.of("chapterId", chapter.chapterId()));
            insertImages(chapter.chapterId(), chapter.imageAssetIds());
        }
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

    private void insertChapter(long articleId, ContentArticleWriteModel.LiteratureChapterWriteModel chapter) {
        Long chapterId = jdbc.queryForObject("""
                INSERT INTO content.literature_chapter (article_id, position, title, body_html, search_text, word_count)
                VALUES (:articleId, :position, :title, :bodyHtml, :searchText, :wordCount)
                RETURNING id
                """, textParameters(chapter).addValue("articleId", articleId), Long.class);
        if (chapterId == null) throw new IllegalStateException("PostgreSQL did not return the created chapter ID");
        insertImages(chapterId, chapter.text().imageAssetIds());
    }

    private void updateChapter(long chapterId, ContentArticleWriteModel.LiteratureChapterWriteModel chapter) {
        requireUpdated(jdbc.update("""
                UPDATE content.literature_chapter
                SET position = :position, title = :title, body_html = :bodyHtml, search_text = :searchText,
                    word_count = :wordCount, updated_at = CURRENT_TIMESTAMP
                WHERE id = :chapterId
                """, textParameters(chapter).addValue("chapterId", chapterId)));
        jdbc.update("DELETE FROM content.literature_chapter_image WHERE chapter_id = :chapterId", Map.of("chapterId", chapterId));
        insertImages(chapterId, chapter.text().imageAssetIds());
    }

    /** 沿用正文：只换顺序与标题。检索文本开头不是旧标题（绕过应用写入的数据）就原样保留，它可以重建 */
    private void renameChapter(long chapterId, ContentArticleWriteModel.LiteratureChapterWriteModel chapter) {
        requireUpdated(jdbc.update("""
                UPDATE content.literature_chapter
                SET position = :position, title = :title,
                    search_text = CASE WHEN starts_with(search_text, title)
                        THEN CAST(:title AS text) || substr(search_text, length(title) + 1) ELSE search_text END,
                    updated_at = CASE WHEN title = :title THEN updated_at ELSE CURRENT_TIMESTAMP END
                WHERE id = :chapterId
                """, new MapSqlParameterSource().addValue("chapterId", chapterId)
                .addValue("position", chapter.position()).addValue("title", chapter.title())));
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

    /** @param assetIds 正文里的本站插图，按首次出现的顺序、已去重 */
    private void insertImages(long chapterId, List<Long> assetIds) {
        if (assetIds.isEmpty()) return;
        MapSqlParameterSource[] rows = new MapSqlParameterSource[assetIds.size()];
        for (int position = 0; position < assetIds.size(); position++) {
            rows[position] = new MapSqlParameterSource()
                    .addValue("chapterId", chapterId).addValue("assetId", assetIds.get(position)).addValue("position", position);
        }
        jdbc.batchUpdate("""
                INSERT INTO content.literature_chapter_image (chapter_id, asset_id, position)
                VALUES (:chapterId, :assetId, :position)
                """, rows);
    }

    private static MapSqlParameterSource textParameters(ContentArticleWriteModel.LiteratureChapterWriteModel chapter) {
        ContentArticleWriteModel.ChapterText text = chapter.text();
        return new MapSqlParameterSource()
                .addValue("position", chapter.position())
                .addValue("title", chapter.title())
                .addValue("bodyHtml", text.sanitizedBodyHtml())
                .addValue("searchText", chapter.title() + "\n" + (text.sanitizedBodyHtml().contains("data-hide")
                        ? ContentBodyMarkup.publicText(text.sanitizedBodyHtml())
                        : text.plainText()))
                .addValue("wordCount", text.wordCount());
    }

    private static void requireUpdated(int updated) {
        if (updated != 1) throw new BusinessException(409, "小说章节在编辑期间已发生变化");
    }

    private record ExistingChapter(long id, int position, String title) { }
}
