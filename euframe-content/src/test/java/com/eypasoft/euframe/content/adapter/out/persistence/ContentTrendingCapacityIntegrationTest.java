package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit capacity rehearsal with synthetic data; records actual production SQL execution plans. */
@EnabledIfSystemProperty(named = "euframe.capacity", matches = "true")
class ContentTrendingCapacityIntegrationTest {
    private static final long AUTHOR = 97_490_001L;
    private static final long FIRST_ARTICLE = 97_500_000L;

    @Test
    void measureColdSqlAndWarmRunsAtRepresentativeSizes() throws Exception {
        var jdbc = new RecordingJdbc(PostgresIntegrationDatabase.dataSource());
        var reader = new JdbcContentFeedReader(jdbc, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        var mapper = JsonMapper.builder().build();
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("serverVersion", jdbc.getJdbcTemplate().queryForObject("SHOW server_version", String.class));
        var samples = new ArrayList<Map<String, Object>>();
        try {
            jdbc.update("""
                    INSERT INTO identity.user_account
                        (id, username, password, status, role, created_at, updated_at, version, token_version)
                    VALUES (:id, 'capacity-author', 'test', 1, 'USER', now(), now(), 0, 0)
                    """, Map.of("id", AUTHOR));
            int previous = 0;
            for (int size : new int[]{10_000, 100_000}) {
                jdbc.update("""
                        INSERT INTO content.article
                            (id, author_id, article_type, status, visibility, title, summary, body_html, content_rating, published_at)
                        SELECT :base + n, :author, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'capacity ' || n, '', '',
                               CASE WHEN n % 4 = 0 THEN 'TEEN' ELSE 'GENERAL' END,
                               TIMESTAMPTZ '2026-01-01' + (n % 365) * INTERVAL '1 day'
                        FROM generate_series(:first, :last) n
                        """, Map.of("base", FIRST_ARTICLE, "author", AUTHOR, "first", previous + 1, "last", size));
                jdbc.update("""
                        INSERT INTO content.article_stat(article_id, view_count, like_count, comment_count, favorite_count)
                        SELECT :base + n, n % 100000, n % 1000, n % 300, n % 200 FROM generate_series(:first, :last) n
                        """, Map.of("base", FIRST_ARTICLE, "first", previous + 1, "last", size));
                jdbc.update("""
                        INSERT INTO content.article_view_daily(article_id, viewed_on, view_count)
                        SELECT :base+n, CAST(:day AS date)-d, 1+n%50
                        FROM generate_series(:first,:last) n CROSS JOIN generate_series(0,29) d
                        WHERE n%10=0
                        """, Map.of("base", FIRST_ARTICLE, "first", previous + 1, "last", size, "day", FeedTestClock.INSTANCE.today()));
                new JdbcArticleTrendingScoreAdapter(jdbc).refreshAll(FeedTestClock.INSTANCE.today());
                jdbc.getJdbcTemplate().execute("ANALYZE content.article");
                jdbc.getJdbcTemplate().execute("ANALYZE content.article_stat");
                jdbc.getJdbcTemplate().execute("ANALYZE content.article_view_daily");
                jdbc.getJdbcTemplate().execute("ANALYZE content.article_trending_score");
                var request = new ContentFeedReader.FeedRequest(null, ContentFeedReader.FeedSort.TRENDING, null,
                        20, ContentRating.GENERAL, List.of(), List.of(), null);
                var durations = new ArrayList<Long>();
                for (int repeat = 0; repeat < 4; repeat++) {
                    long started = System.nanoTime();
                    var result = reader.read(request);
                    durations.add((System.nanoTime() - started) / 1_000_000);
                    assertThat(result).hasSize(20);
                }
                String plan = jdbc.queryForObject("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + jdbc.candidateSql,
                        jdbc.candidateParameters, String.class);
                samples.add(Map.of("articles", size, "dailyViewRows", size * 3, "applicationCache", "bypassed", "sqlReadMillis", durations,
                        "plan", mapper.readTree(plan), "sql", jdbc.candidateSql));
                previous = size;
            }
            evidence.put("samples", samples);
            Path output = Path.of(System.getProperty("euframe.capacity.output", "target/trending-capacity.json"));
            Files.createDirectories(output.toAbsolutePath().getParent());
            Files.writeString(output, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(evidence));
        } finally {
            jdbc.update("DELETE FROM content.article WHERE author_id = :id", Map.of("id", AUTHOR));
            jdbc.update("DELETE FROM identity.user_account WHERE id = :id", Map.of("id", AUTHOR));
        }
    }

    private static final class RecordingJdbc extends NamedParameterJdbcTemplate {
        private String candidateSql;
        private SqlParameterSource candidateParameters;

        RecordingJdbc(DataSource dataSource) { super(dataSource); }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource parameters, RowMapper<T> rowMapper) {
            if (sql.startsWith("WITH candidates AS MATERIALIZED")) {
                candidateSql = sql;
                candidateParameters = parameters;
            }
            return super.query(sql, parameters, rowMapper);
        }
    }
}
