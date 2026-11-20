package com.eypasoft.euframe.recommendation.engine.adapter.out.persistence;

import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 首页推荐线上指标的读写（recommendation.home_feed_daily_stat，见 V75）。每次写都是在那一行上累加的 upsert：
 * 并发的请求在行锁上排队，数不会丢。
 */
@Repository
public class JdbcHomeFeedStatAdapter implements HomeFeedStatPort {
    private static final String ADD = """
            INSERT INTO recommendation.home_feed_daily_stat AS stat (stat_date, scope_type, reason, impressions, clicks)
            VALUES (:day, :scope, :reason, :impressions, :clicks)
            ON CONFLICT (stat_date, scope_type, reason) DO UPDATE
            SET impressions = stat.impressions + EXCLUDED.impressions,
                clicks = stat.clicks + EXCLUDED.clicks
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcHomeFeedStatAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按理由的枚举顺序逐行写：同时要写好几行的两个请求锁行的顺序一致，不会互相等成死锁。 */
    @Override
    public void addImpressions(LocalDate day, Map<RecallChannel, Integer> counts) {
        if (counts.isEmpty()) return;
        jdbc.batchUpdate(ADD, new EnumMap<>(counts).entrySet().stream()
                .map(count -> row(day, count.getKey(), count.getValue(), 0))
                .toArray(SqlParameterSource[]::new));
    }

    @Override
    public void addClick(LocalDate day, RecallChannel reason) {
        jdbc.update(ADD, row(day, reason, 0, 1));
    }

    @Override
    public void addObserved(LocalDate day, String scope, Map<RecallChannel, Integer> impressions, Map<RecallChannel, Integer> clicks) {
        var rows = new java.util.ArrayList<SqlParameterSource>();
        for (RecallChannel reason : RecallChannel.values()) {
            int shown = impressions.getOrDefault(reason, 0);
            int opened = clicks.getOrDefault(reason, 0);
            if (shown > 0 || opened > 0) rows.add(row(day, reason, shown, opened).addValue("scope", scope));
        }
        if (!rows.isEmpty()) jdbc.batchUpdate(ADD, rows.toArray(SqlParameterSource[]::new));
    }

    @Override
    public List<DailyStat> find(LocalDate from, LocalDate to) {
        return find(from, to, "ALL");
    }

    @Override
    public List<DailyStat> find(LocalDate from, LocalDate to, String scope) {
        return jdbc.query("""
                SELECT stat_date, reason, sum(impressions) AS impressions, sum(clicks) AS clicks
                FROM recommendation.home_feed_daily_stat
                WHERE stat_date BETWEEN :from AND :to
                  AND ((:scope = 'ALL' AND scope_type <> 'LEGACY') OR scope_type = :scope)
                GROUP BY stat_date, reason
                ORDER BY stat_date, reason
                """, new MapSqlParameterSource("from", from).addValue("to", to).addValue("scope", scope),
                (rs, rowNumber) -> new DailyStat(rs.getObject("stat_date", LocalDate.class),
                        RecallChannel.valueOf(rs.getString("reason")), rs.getLong("impressions"), rs.getLong("clicks")));
    }

    private static MapSqlParameterSource row(LocalDate day, RecallChannel reason, long impressions, long clicks) {
        return new MapSqlParameterSource("day", day)
                .addValue("reason", reason.name())
                .addValue("scope", "LEGACY")
                .addValue("impressions", impressions)
                .addValue("clicks", clicks);
    }
}
