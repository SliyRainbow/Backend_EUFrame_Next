package com.eypasoft.euframe.content.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 给作品挂标签：按名字找标签（没有就建），是别名的换成规范标签，去重后按填写顺序挂上。
 *
 * <p>投稿/编辑与审核改标签两个入口共用这一份，别名替换只有一处实现。去重是必要的：
 * 「暮光闪闪」和「紫悦」同时填了，换完是同一个标签，直接插会撞主键。</p>
 */
final class JdbcArticleTagWriter {
    /**
     * upsert 顺带锁住标签行：正在合并这个标签的事务（它先锁标签行）提交之前，这里会等着。
     * 查别名必须是下一条语句：READ COMMITTED 下一条语句只看得到它开始之前提交的数据，
     * 和 upsert 写成一条就看不到等待期间合并刚登记的别名，作品会挂上已经并掉的标签。
     */
    private static final String UPSERT = """
            INSERT INTO content.tag (name, normalized_name)
            VALUES (:name, :normalized)
            ON CONFLICT (normalized_name) DO UPDATE SET name = EXCLUDED.name
            RETURNING id
            """;
    private static final String CANONICAL = "SELECT canonical_tag_id FROM content.tag_alias WHERE tag_id = :tagId";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcArticleTagWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 调用方负责先删掉作品原有的标签（新建的作品本来就没有）。 */
    void write(long articleId, List<String> names) {
        Set<Long> attached = new HashSet<>();
        int position = 0;
        for (String name : names) {
            Long upserted = jdbc.queryForObject(UPSERT,
                    Map.of("name", name, "normalized", name.toLowerCase(Locale.ROOT)), Long.class);
            if (upserted == null) continue;
            long tagId = jdbc.queryForList(CANONICAL, Map.of("tagId", upserted), Long.class).stream()
                    .findFirst().orElse(upserted);
            if (!attached.add(tagId)) continue;
            jdbc.update("""
                    INSERT INTO content.article_tag (article_id, tag_id, position)
                    VALUES (:articleId, :tagId, :position)
                    """, new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("tagId", tagId)
                    .addValue("position", position++));
        }
    }
}
