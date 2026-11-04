package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 按稳定子项 id 原位更新时，各品类共同的对账步骤：提交的已有 id 必须属于本文章，不再出现的行删除。
 *
 * <p>保留行随后由各写入器挪到临时序号、再逐行写回——挪法因各表的唯一约束而异
 * （曲目还要同时避开碟号+曲号），所以留在各写入器里。</p>
 */
final class JdbcChildRows {

    /** 保留行先整体加上这个偏移，再逐行写回目标序号，避免中途撞上 (article_id, position) 唯一约束。 */
    static final int TEMPORARY_POSITION_OFFSET = 1_000_000_000;

    /** 带稳定 id、按 article_id 归属的子项表。表名只来自这里，不拼接任何外部输入。 */
    enum Table {
        VIDEO_EPISODE("content.video_episode"),
        MUSIC_TRACK("content.music_track"),
        GALLERY_IMAGE("content.gallery_image"),
        GAME_RELEASE("content.game_release"),
        GAME_PACKAGE("content.game_package"),
        GAME_DOWNLOAD_LINK("content.game_download_link"),
        LITERATURE_CHAPTER("content.literature_chapter");

        private final String qualifiedName;

        Table(String qualifiedName) {
            this.qualifiedName = qualifiedName;
        }
    }

    private JdbcChildRows() {
    }

    /**
     * @param retained 本次提交里沿用的已有子项 id
     * @param foreignIdMessage 提交了别的文章的子项 id 时的报错
     */
    static void deleteRemoved(
            NamedParameterJdbcTemplate jdbc, Table table, long articleId, Set<Long> retained, String foreignIdMessage
    ) {
        Set<Long> existing = new HashSet<>(jdbc.queryForList(
                "SELECT id FROM " + table.qualifiedName + " WHERE article_id = :articleId",
                Map.of("articleId", articleId), Long.class
        ));
        deleteRemoved(jdbc, table, articleId, existing, retained, foreignIdMessage);
    }

    /** 调用方已经读过现有行（还要别的列）时用，免得再查一遍 id */
    static void deleteRemoved(
            NamedParameterJdbcTemplate jdbc, Table table, long articleId, Set<Long> existing, Set<Long> retained,
            String foreignIdMessage
    ) {
        if (!existing.containsAll(retained)) throw new BusinessException(foreignIdMessage);
        Set<Long> removed = new HashSet<>(existing);
        removed.removeAll(retained);
        if (removed.isEmpty()) return;
        jdbc.update("DELETE FROM " + table.qualifiedName + " WHERE article_id = :articleId AND id IN (:ids)",
                new MapSqlParameterSource().addValue("articleId", articleId).addValue("ids", removed));
    }
}
