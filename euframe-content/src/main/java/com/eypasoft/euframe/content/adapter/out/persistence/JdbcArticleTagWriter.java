package com.eypasoft.euframe.content.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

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
            SELECT u.name, u.normalized
            FROM unnest(CAST(:names AS text[]), CAST(:normalized AS text[])) AS u(name, normalized)
            ORDER BY u.normalized
            ON CONFLICT (normalized_name) DO UPDATE SET name = content.tag.name
            RETURNING normalized_name, id
            """;
    private static final String CANONICAL =
            "SELECT tag_id, canonical_tag_id FROM content.tag_alias WHERE tag_id IN (:tagIds)";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcArticleTagWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 先按规范名升序完成行锁获取以消除并发 AB/BA 死锁并保留已存在的标准显示大小写，
     * 再按作者原始填写顺序去重绑定至作品标签关联表。
     */
    void write(long articleId, List<String> names) {
        if (names == null || names.isEmpty()) return;
        Map<String, String> displayByNormalized = new TreeMap<>();
        List<String> orderedNormalized = new ArrayList<>(names.size());
        for (String name : names) {
            if (name == null || name.isBlank()) continue;
            String normalized = name.toLowerCase(Locale.ROOT);
            displayByNormalized.putIfAbsent(normalized, name);
            orderedNormalized.add(normalized);
        }
        if (displayByNormalized.isEmpty()) return;

        String[] namesArray = new String[displayByNormalized.size()];
        String[] normalizedArray = new String[displayByNormalized.size()];
        int idx = 0;
        for (var entry : displayByNormalized.entrySet()) {
            normalizedArray[idx] = entry.getKey();
            namesArray[idx] = entry.getValue();
            idx++;
        }

        Map<String, Long> tagIdByNormalized = new HashMap<>(displayByNormalized.size());
        jdbc.query(UPSERT, new MapSqlParameterSource()
                .addValue("names", namesArray)
                .addValue("normalized", normalizedArray), rs -> {
            tagIdByNormalized.put(rs.getString("normalized_name"), rs.getLong("id"));
        });
        if (tagIdByNormalized.isEmpty()) return;

        Map<Long, Long> canonicalByTagId = new HashMap<>(tagIdByNormalized.size());
        jdbc.query(CANONICAL, Map.of("tagIds", tagIdByNormalized.values()), rs -> {
            canonicalByTagId.put(rs.getLong("tag_id"), rs.getLong("canonical_tag_id"));
        });

        Set<Long> attached = new HashSet<>();
        List<MapSqlParameterSource> batch = new ArrayList<>(orderedNormalized.size());
        int position = 0;
        for (String normalized : orderedNormalized) {
            Long upsertedId = tagIdByNormalized.get(normalized);
            if (upsertedId == null) continue;
            long tagId = canonicalByTagId.getOrDefault(upsertedId, upsertedId);
            if (!attached.add(tagId)) continue;
            batch.add(new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("tagId", tagId)
                    .addValue("position", position++));
        }
        if (!batch.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO content.article_tag (article_id, tag_id, position)
                    VALUES (:articleId, :tagId, :position)
                    """, batch.toArray(MapSqlParameterSource[]::new));
        }
    }
}
