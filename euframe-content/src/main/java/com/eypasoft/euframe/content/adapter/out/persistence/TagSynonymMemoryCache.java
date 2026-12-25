package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于数据库脏队列序号校验的进程内标签同义词缓存。
 *
 * <p>所有辅助查询统一使用 {@code RowCallbackHandler}，避免覆盖集成容量测试对主查询 {@code RowMapper} 执行计划的捕获。
 * 当 {@code content.tag} 或 {@code content.tag_alias} 未发生变更时，通过单行主键点查（{@code ('SYNONYMS', 0)}）直接命中内存快照，
 * 消除每次按键联想、综合搜索及 5 秒后台对账对标签与同义词表的重复全表连接。</p>
 */
@Component
public class TagSynonymMemoryCache {
    private static final long UNINITIALIZED_REVISION = -1L;

    record EquivalenceGroup(long canonicalTagId, List<String> terms) {
    }

    record CachedDictionary(
            long revisionSeq,
            SynonymSnapshot meiliSnapshot,
            Map<String, EquivalenceGroup> equivalenceByNormalized
    ) {
    }

    private final AtomicLong localInvalidationEpoch = new AtomicLong(0L);
    private volatile CachedEntry cached;

    private record CachedEntry(NamedParameterJdbcTemplate sourceJdbc, long invalidationEpoch, CachedDictionary data) {
    }

    public void invalidate() {
        localInvalidationEpoch.incrementAndGet();
        cached = null;
    }

    public SynonymSnapshot snapshot(NamedParameterJdbcTemplate jdbc) {
        return resolve(jdbc).meiliSnapshot();
    }

    Map<String, EquivalenceGroup> equivalenceGroups(NamedParameterJdbcTemplate jdbc) {
        return resolve(jdbc).equivalenceByNormalized();
    }

    CachedDictionary resolve(NamedParameterJdbcTemplate jdbc) {
        long epoch = localInvalidationEpoch.get();
        long dbRevision = probeDatabaseSynonymRevision(jdbc);
        CachedEntry current = cached;
        if (current != null
                && current.sourceJdbc() == jdbc
                && current.invalidationEpoch() == epoch
                && dbRevision != UNINITIALIZED_REVISION
                && current.data().revisionSeq() == dbRevision) {
            return current.data();
        }
        CachedDictionary loaded = loadFromDatabase(jdbc, dbRevision == UNINITIALIZED_REVISION ? 0L : dbRevision);
        if (dbRevision != UNINITIALIZED_REVISION) {
            cached = new CachedEntry(jdbc, epoch, loaded);
        }
        return loaded;
    }

    private static long probeDatabaseSynonymRevision(NamedParameterJdbcTemplate jdbc) {
        long[] holder = {0L};
        try {
            jdbc.query("""
                    SELECT revision_seq
                    FROM system.search_index_dirty
                    WHERE scope = 'SYNONYMS' AND target_id = 0
                    """, new MapSqlParameterSource(), rs -> {
                holder[0] = rs.getLong("revision_seq");
            });
            return holder[0];
        } catch (DataAccessException ignored) {
            // 兼容使用桩模板或未加载脏队列表的单测切片环境
            return UNINITIALIZED_REVISION;
        }
    }

    private static CachedDictionary loadFromDatabase(NamedParameterJdbcTemplate jdbc, long revisionSeq) {
        Map<Long, LinkedHashSet<String>> groups = new LinkedHashMap<>();
        jdbc.query("""
                SELECT canonical.id AS canonical_id, canonical.name AS canonical_name, alias_tag.name AS alias_name
                FROM content.tag_alias alias
                JOIN content.tag canonical ON canonical.id = alias.canonical_tag_id
                JOIN content.tag alias_tag ON alias_tag.id = alias.tag_id
                ORDER BY canonical.id, alias_tag.id
                """, new MapSqlParameterSource(), rs -> {
            long canonicalId = rs.getLong("canonical_id");
            LinkedHashSet<String> terms = groups.computeIfAbsent(canonicalId, ignored -> new LinkedHashSet<>());
            addCleanTerm(terms, rs.getString("canonical_name"));
            addCleanTerm(terms, rs.getString("alias_name"));
        });

        Map<String, LinkedHashSet<String>> bidirectional = new LinkedHashMap<>();
        Map<String, EquivalenceGroup> equivalenceByNormalized = new LinkedHashMap<>();
        int validGroups = 0;

        for (Map.Entry<Long, LinkedHashSet<String>> entry : groups.entrySet()) {
            long canonicalId = entry.getKey();
            Map<String, String> distinctByLower = new LinkedHashMap<>();
            for (String term : entry.getValue()) {
                distinctByLower.putIfAbsent(term.toLowerCase(Locale.ROOT), term);
            }
            if (distinctByLower.size() < 2) continue;
            validGroups++;
            List<String> groupTerms = List.copyOf(distinctByLower.values());
            EquivalenceGroup eqGroup = new EquivalenceGroup(canonicalId, groupTerms);
            for (Map.Entry<String, String> current : distinctByLower.entrySet()) {
                equivalenceByNormalized.put(current.getKey(), eqGroup);
                LinkedHashSet<String> others = bidirectional.computeIfAbsent(current.getKey(), ignored -> new LinkedHashSet<>());
                for (Map.Entry<String, String> target : distinctByLower.entrySet()) {
                    if (!current.getKey().equals(target.getKey())) {
                        others.add(target.getValue());
                    }
                }
            }
        }

        Map<String, List<String>> formatted = new LinkedHashMap<>(bidirectional.size());
        bidirectional.forEach((key, values) -> {
            if (!values.isEmpty()) formatted.put(key, List.copyOf(values));
        });
        SynonymSnapshot snapshot = new SynonymSnapshot(revisionSeq, validGroups, Map.copyOf(formatted));
        return new CachedDictionary(revisionSeq, snapshot, Map.copyOf(equivalenceByNormalized));
    }

    private static void addCleanTerm(Set<String> target, String value) {
        if (value == null) return;
        String trimmed = value.trim();
        if (!trimmed.isEmpty()) target.add(trimmed);
    }
}
