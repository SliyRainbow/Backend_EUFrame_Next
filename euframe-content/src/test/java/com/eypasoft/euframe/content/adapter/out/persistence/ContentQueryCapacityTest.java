package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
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

/** Reproducible synthetic baseline against disposable PostgreSQL. No wall-clock CI assertions. */
class ContentQueryCapacityTest {
    @Test
    void recordsRealPlansAndChecksSearchAndPaginationSemantics() throws Exception {
        int rows = Integer.getInteger("capacity.rows", 5000);
        assertThat(rows).isBetween(1000, 1_000_000);
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var capturing = new CapturingJdbc(source);
        var search = new JdbcContentSearchReader(capturing,
                ContentPolicyTestFixture.allowingReads());
        var feed = new JdbcContentFeedReader(capturing, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        long owner = 9799001;
        long base = 9799001000L;
        var report = new LinkedHashMap<String, Object>();
        report.put("rows", rows);
        report.put("database", jdbc.queryForObject("SHOW server_version", String.class));
        report.put("scope", "Local SQL baseline, not production capacity acceptance");
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version) "
                + "VALUES(?,'capacity-probe','x','USER',1,now(),now(),0,0)", owner);
        try {
            jdbc.update("""
                    INSERT INTO content.article(id,author_id,article_type,status,visibility,title,summary,body_html,
                                                search_text,content_rating,published_at)
                    SELECT ? + n, ?, (ARRAY['VIDEO','MUSIC','GALLERY','LITERATURE','GAME'])[1+n%5],
                        CASE WHEN n%11=0 THEN 'DRAFT' ELSE 'PUBLISHED' END, 'PUBLIC',
                        'content '||n, 'summary', '<p>财务安全验证关键字；数据一致性</p>',
                        'content '||n||' 财务安全验证关键字 数据一致性',
                        CASE WHEN n%13=0 THEN 'ADULT' ELSE 'GENERAL' END, now()-make_interval(secs=>n)
                    FROM generate_series(1,?) n
                    """, base, owner, rows);
            jdbc.update("INSERT INTO content.article_stat(article_id,view_count,like_count) "
                    + "SELECT id,id%1000,id%100 FROM content.article WHERE author_id=?", owner);
            new JdbcArticleTrendingScoreAdapter(new NamedParameterJdbcTemplate(source))
                    .refreshAll(FeedTestClock.INSTANCE.today());
            jdbc.execute("ANALYZE content.article");
            jdbc.execute("ANALYZE content.article_stat");
            jdbc.execute("ANALYZE content.article_trending_score");
            long visible = jdbc.queryForObject(
                    "SELECT count(*) FROM content.article WHERE author_id=? AND status='PUBLISHED' AND content_rating='GENERAL'",
                    Long.class, owner);

            for (String keyword : List.of("安全验证", "安全", "content")) {
                var overview = search.overview(keyword, 8, ContentRating.GENERAL);
                assertThat(overview.values().stream().mapToLong(page -> page.totalElements()).sum()).isEqualTo(visible);
                assertThat(overview.values()).allSatisfy(page -> assertThat(page.content()).hasSize(8));
                capturing.savePlan("overview-" + keyword, report);
            }
            for (ContentFeedReader.FeedSort sort : ContentFeedReader.FeedSort.values()) {
                for (ArticleType type : new ArticleType[]{null, ArticleType.VIDEO}) {
                    var request = new ContentFeedReader.FeedRequest(type, sort, null, 21, ContentRating.GENERAL, List.of(), List.of());
                    var page = feed.read(request);
                    assertThat(page).hasSize(21);
                    capturing.savePlan("feed-" + sort + "-" + type, report);
                }
            }
            for (int page : new int[]{0, Math.min(200, rows / 100)}) {
                for (boolean popular : new boolean[]{false, true}) {
                    var result = search.search("安全验证", null, new PageWindow(page, 20), popular, ContentRating.GENERAL);
                    assertThat(result.totalElements()).isEqualTo(visible);
                    String order = popular ? "s.like_count DESC, a.id DESC" : "a.published_at DESC, a.id DESC";
                    var expected = jdbc.queryForList("""
                            SELECT a.id FROM content.article a JOIN content.article_stat s ON s.article_id=a.id
                            WHERE a.author_id=? AND a.status='PUBLISHED' AND a.content_rating='GENERAL'
                            ORDER BY
                            """ + order + " LIMIT 20 OFFSET ?", Long.class, owner, page * 20);
                    assertThat(result.content().stream().map(row -> row.id())).containsExactlyElementsOf(expected);
                    capturing.savePlan("search-" + (popular ? "popular-" : "latest-") + "page-" + page, report);
                }
            }
            Files.createDirectories(Path.of("target"));
            JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValue(Path.of("target", "capacity-sql.json").toFile(), report);
        } finally {
            jdbc.update("DELETE FROM content.article WHERE author_id=?", owner);
            jdbc.update("DELETE FROM identity.user_account WHERE id=?", owner);
        }
    }

    private static class CapturingJdbc extends NamedParameterJdbcTemplate {
        private String sql;
        private SqlParameterSource parameters;
        CapturingJdbc(DataSource source) { super(source); }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource parameters, RowMapper<T> mapper) {
            this.sql = sql;
            this.parameters = parameters;
            return super.query(sql, parameters, mapper);
        }

        void savePlan(String label, Map<String, Object> report) throws Exception {
            String query = sql;
            SqlParameterSource bound = parameters;
            var explain = super.queryForObject("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + query, bound, String.class);
            var samples = new ArrayList<Double>();
            for (int iteration = 0; iteration < 5; iteration++) {
                long started = System.nanoTime();
                super.query(query, bound, (row, index) -> row.getLong(1));
                samples.add((System.nanoTime() - started) / 1_000_000.0);
            }
            report.put(label, Map.of("plan", JsonMapper.builder().build().readTree(explain), "elapsedMs", samples));
        }
    }
}
