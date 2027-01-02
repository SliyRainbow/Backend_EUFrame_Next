package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link JdbcForumTopicAdapter#searchPublished} and
 * {@link JdbcForumTopicAdapter#countPublishedByKeyword} emit the trigram-index-friendly
 * 3-way {@code UNION} predicate and preserve full functional parity across title,
 * body-access-gated {@code search_text}, tag, and multi-token searches.
 */
class JdbcForumTopicAdapterSearchTest {

    private static final long BOARD_ID = 9_610_001L;
    private static final long AUTHOR_ID = 9_610_101L;
    private static final long MEMBER_ID = 9_610_102L;
    private static final long VIP_ID = 9_610_103L;
    private static final long REPLIER_ID = 9_610_104L;
    private static final long BOARD_MOD_ID = 9_610_105L;
    private static final long GLOBAL_MOD_ID = 9_610_106L;
    private static final long TAG_ALPHA_ID = 9_610_201L;
    private static final long TAG_BETA_ID = 9_610_202L;
    private static final long SUBJECT_GAMMA_ID = 9_610_203L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private CapturingNamedJdbc capturingJdbc;
    private JdbcForumTopicAdapter adapter;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        capturingJdbc = new CapturingNamedJdbc(dataSource);
        adapter = new JdbcForumTopicAdapter(capturingJdbc, new JsoupForumContentSanitizer());
        cleanup();

        seedUser(AUTHOR_ID, "forum-search-author-");
        seedUser(MEMBER_ID, "forum-search-member-");
        seedUser(VIP_ID, "forum-search-vip-");
        seedUser(REPLIER_ID, "forum-search-replier-");
        seedUser(BOARD_MOD_ID, "forum-search-boardmod-");
        seedUser(GLOBAL_MOD_ID, "forum-search-globalmod-");

        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, 'search-trgm-probe', '搜索索引测试版块', 0, 'ACTIVE')
                """, BOARD_ID);
        jdbc.update("INSERT INTO forum.board_moderator (board_id, user_id, granted_by) VALUES (?, ?, ?)",
                BOARD_ID, BOARD_MOD_ID, GLOBAL_MOD_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void generatedSqlUsesThreeWayTrigramUnionForBothSearchAndCount() {
        ForumSearchViewer viewer = new ForumSearchViewer(MEMBER_ID, true, false);

        adapter.searchPublished("trgm_alpha trgm%beta", 0, 20, viewer);
        String searchSql = capturingJdbc.lastSql;
        SqlParameterSource searchParams = capturingJdbc.lastParams;
        assertUnionKeywordStructure(searchSql, searchParams, 2);
        assertTrue(searchSql.contains("tag_matched AS MATERIALIZED ("),
                "Expected searchPublished to precompute tag_matched CTE:\n" + searchSql);
        assertTrue(searchSql.contains("LEFT JOIN tag_matched tm ON tm.topic_id = t.id"),
                "Expected searchPublished to LEFT JOIN tag_matched:\n" + searchSql);
        assertTrue(searchSql.contains("WHEN (tm.topic_id IS NOT NULL) THEN 100"),
                "Expected relevance CASE to check tm.topic_id IS NOT NULL:\n" + searchSql);
        assertFalse(searchSql.contains("WHERE tt.topic_id = t.id"),
                "Expected no correlated tag EXISTS in searchPublished:\n" + searchSql);
        assertEquals("%trgm\\_alpha%", searchParams.getValue("fkw_0"));
        assertEquals("%trgm\\%beta%", searchParams.getValue("fkw_1"));
        assertEquals(MEMBER_ID, searchParams.getValue("viewerId"));
        assertEquals(true, searchParams.getValue("vip"));
        assertEquals(false, searchParams.getValue("moderator"));

        adapter.countPublishedByKeyword("trgm_alpha trgm%beta", viewer);
        String countSql = capturingJdbc.lastSql;
        SqlParameterSource countParams = capturingJdbc.lastParams;
        assertUnionKeywordStructure(countSql, countParams, 2);
        assertEquals("%trgm\\_alpha%", countParams.getValue("fkw_0"));
        assertEquals("%trgm\\%beta%", countParams.getValue("fkw_1"));
        assertEquals(MEMBER_ID, countParams.getValue("viewerId"));
        assertEquals(true, countParams.getValue("vip"));
        assertEquals(false, countParams.getValue("moderator"));

        // Blank keyword short-circuits to FALSE without emitting UNION subqueries or tag_matched CTE
        assertEquals(0L, adapter.countPublishedByKeyword("   ", viewer));
        assertTrue(capturingJdbc.lastSql.contains("AND FALSE"),
                "Expected blank keyword count to emit FALSE:\n" + capturingJdbc.lastSql);
        assertFalse(capturingJdbc.lastSql.contains("UNION"),
                "Expected blank keyword count not to emit UNION:\n" + capturingJdbc.lastSql);

        assertTrue(adapter.searchPublished("   ", 0, 20, viewer).isEmpty());
        assertTrue(capturingJdbc.lastSql.contains("AND FALSE"),
                "Expected blank keyword search to emit FALSE:\n" + capturingJdbc.lastSql);
        assertFalse(capturingJdbc.lastSql.contains("tag_matched"),
                "Expected blank keyword search not to emit tag_matched CTE:\n" + capturingJdbc.lastSql);
        assertFalse(capturingJdbc.lastSql.contains("UNION"),
                "Expected blank keyword search not to emit UNION:\n" + capturingJdbc.lastSql);
    }

    @Test
    void searchMatchesTitleBodyWithAccessGatesAndTagsWithCountParity() {
        ForumSearchViewer anonymous = ForumSearchViewer.anonymous();
        ForumSearchViewer member = new ForumSearchViewer(MEMBER_ID, false, false);
        ForumSearchViewer vip = new ForumSearchViewer(VIP_ID, true, false);
        ForumSearchViewer replier = new ForumSearchViewer(REPLIER_ID, false, false);
        ForumSearchViewer author = new ForumSearchViewer(AUTHOR_ID, false, false);
        ForumSearchViewer boardMod = new ForumSearchViewer(BOARD_MOD_ID, false, false);
        ForumSearchViewer globalMod = new ForumSearchViewer(GLOBAL_MOD_ID, false, true);

        long titleTopic = seedTopic("TrgmProbe Title Match", "unrelated body", "PUBLIC", "PUBLISHED");
        long publicBodyTopic = seedTopic("Plain Public Topic", "contains trgmprobe in public body", "PUBLIC", "PUBLISHED");
        long signinBodyTopic = seedTopic("Signin Gated Topic", "contains trgmprobe in signin body", "SIGNIN", "PUBLISHED");
        long vipBodyTopic = seedTopic("Vip Gated Topic", "contains trgmprobe in vip body", "VIP", "PUBLISHED");
        long replyBodyTopic = seedTopic("Reply Gated Topic", "contains trgmprobe in reply body", "REPLY", "PUBLISHED");
        long tagTopic = seedTopic("Tagged Topic", "plain text", "PUBLIC", "PUBLISHED");
        long subjectTopic = seedTopic("Subject Topic", "plain text", "PUBLIC", "PUBLISHED");
        long draftTopic = seedTopic("TrgmProbe Draft Topic", "trgmprobe draft body", "PUBLIC", "DRAFT");

        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html, status)
                VALUES (?, ?, 1, '<p>replied</p>', 'PUBLISHED')
                """, replyBodyTopic, REPLIER_ID);
        // Deleted reply must NOT unlock REPLY-gated body search
        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html, status)
                VALUES (?, ?, 2, '<p>deleted reply</p>', 'DELETED')
                """, replyBodyTopic, MEMBER_ID);

        jdbc.update("INSERT INTO forum.tag (id, kind, name) VALUES (?, 'TAG', 'trgmprobe-tag')", TAG_ALPHA_ID);
        jdbc.update("INSERT INTO forum.tag (id, kind, name) VALUES (?, 'TOPIC', 'trgmprobe-subject')", SUBJECT_GAMMA_ID);
        jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?)", tagTopic, TAG_ALPHA_ID);
        jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?)", subjectTopic, SUBJECT_GAMMA_ID);
        jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?)", draftTopic, TAG_ALPHA_ID);

        // Anonymous sees title, public body, tag, and subject matches (never draft or gated bodies)
        assertSearchAndCount("trgmprobe", anonymous, List.of(titleTopic, publicBodyTopic, tagTopic, subjectTopic));

        // Signed-in regular member additionally unlocks SIGNIN body, not VIP or REPLY (deleted reply ignored)
        assertSearchAndCount("trgmprobe", member, List.of(titleTopic, publicBodyTopic, signinBodyTopic, tagTopic, subjectTopic));

        // VIP unlocks SIGNIN + VIP bodies, still not REPLY
        assertSearchAndCount("trgmprobe", vip, List.of(titleTopic, publicBodyTopic, signinBodyTopic, vipBodyTopic, tagTopic, subjectTopic));

        // Replier unlocks SIGNIN + REPLY bodies, not VIP
        assertSearchAndCount("trgmprobe", replier, List.of(titleTopic, publicBodyTopic, signinBodyTopic, replyBodyTopic, tagTopic, subjectTopic));

        // Author, board moderator, and global moderator unlock all published bodies (still excluding DRAFT)
        List<Long> allPublished = List.of(
                titleTopic, publicBodyTopic, signinBodyTopic, vipBodyTopic, replyBodyTopic, tagTopic, subjectTopic);
        assertSearchAndCount("trgmprobe", author, allPublished);
        assertSearchAndCount("trgmprobe", boardMod, allPublished);
        assertSearchAndCount("trgmprobe", globalMod, allPublished);
    }

    @Test
    void multiTokenSearchPreservesAndSemanticsAcrossTitleBodyAndTags() {
        ForumSearchViewer anonymous = ForumSearchViewer.anonymous();
        ForumSearchViewer vip = new ForumSearchViewer(VIP_ID, true, false);

        long titleAndTag = seedTopic("QuartzGuide Overview", "general content", "PUBLIC", "PUBLISHED");
        long titleAndPublicBody = seedTopic("QuartzGuide Reference", "deep dive on trigramunion", "PUBLIC", "PUBLISHED");
        long titleAndVipBody = seedTopic("QuartzGuide Secrets", "vip notes on trigramunion", "VIP", "PUBLISHED");
        long onlyFirstToken = seedTopic("QuartzGuide Alone", "no second token here", "PUBLIC", "PUBLISHED");

        jdbc.update("INSERT INTO forum.tag (id, kind, name) VALUES (?, 'TAG', 'trigramunion-tag')", TAG_BETA_ID);
        jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?)", titleAndTag, TAG_BETA_ID);

        // Anonymous matches topics where both tokens match across title + tag or title + public body
        assertSearchAndCount("quartzguide trigramunion", anonymous, List.of(titleAndTag, titleAndPublicBody));

        // VIP additionally unlocks the topic whose second token is in a VIP-gated body
        assertSearchAndCount("quartzguide trigramunion", vip, List.of(titleAndTag, titleAndPublicBody, titleAndVipBody));

        // Single-token sanity check confirms onlyFirstToken exists and matches the first token alone
        assertEquals(4L, adapter.countPublishedByKeyword("quartzguide", anonymous));
        assertTrue(adapter.searchPublished("quartzguide", 0, 20, anonymous)
                .stream().map(TopicRecord::id).toList().contains(onlyFirstToken));
    }

    @Test
    void trigramIndexesAreUsableByPlannerInSearchAndCountQueries() {
        jdbc.update("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status, published_at)
                SELECT ?, ?, 'DISCUSSION', 'filler-topic-' || lpad(g::text, 5, '0'),
                       '<p>filler body ' || lpad(g::text, 5, '0') || '</p>',
                       'filler body ' || lpad(g::text, 5, '0'), 'PUBLISHED', CURRENT_TIMESTAMP
                  FROM generate_series(1, 3000) AS g
                """, BOARD_ID, AUTHOR_ID);
        jdbc.update("""
                INSERT INTO forum.tag (id, kind, name)
                SELECT 9_611_000 + g, 'TAG', 'filler-tag-' || lpad(g::text, 5, '0')
                  FROM generate_series(1, 3000) AS g
                """);
        jdbc.update("""
                INSERT INTO forum.topic_tag (topic_id, tag_id)
                SELECT t.id, 9_611_001 + (row_number() OVER (ORDER BY t.id) - 1) % 3000
                  FROM forum.topic t
                 WHERE t.board_id = ?
                """, BOARD_ID);

        long rareTitle = seedTopic("zxqv1 title", "common text", "PUBLIC", "PUBLISHED");
        long rareBody = seedTopic("Common Topic", "contains zxqv2 inside", "PUBLIC", "PUBLISHED");
        long rareTagTopic = seedTopic("Another Common Topic", "common text", "PUBLIC", "PUBLISHED");
        long rareReplyBody = seedTopic("Reply Gated Common Topic", "contains zxqv4 inside", "REPLY", "PUBLISHED");
        jdbc.update("INSERT INTO forum.tag (id, kind, name) VALUES (?, 'TAG', 'zxqv3')", TAG_ALPHA_ID);
        jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?)", rareTagTopic, TAG_ALPHA_ID);
        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html, status)
                SELECT t.id, ?, 1, '<p>filler reply</p>', 'PUBLISHED'
                  FROM forum.topic t
                 WHERE t.board_id = ? AND t.id <> ?
                """, REPLIER_ID, BOARD_ID, rareReplyBody);
        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html, status)
                VALUES (?, ?, 1, '<p>unlocked reply</p>', 'PUBLISHED')
                """, rareReplyBody, REPLIER_ID);

        jdbc.execute("VACUUM ANALYZE forum.topic");
        jdbc.execute("VACUUM ANALYZE forum.tag");
        jdbc.execute("VACUUM ANALYZE forum.topic_tag");
        jdbc.execute("VACUUM ANALYZE forum.reply");
        jdbc.execute("VACUUM ANALYZE forum.board_moderator");

        ForumSearchViewer anonymous = ForumSearchViewer.anonymous();
        ForumSearchViewer replier = new ForumSearchViewer(REPLIER_ID, false, false);

        assertEquals(1L, adapter.countPublishedByKeyword("zxqv1", anonymous));
        String countPlan = capturingJdbc.explainLast();
        assertTrue(countPlan.contains("idx_topic_title_trgm"),
                "Expected countPublishedByKeyword plan to use idx_topic_title_trgm:\n" + countPlan);
        assertTrue(countPlan.contains("idx_topic_search_text_trgm"),
                "Expected countPublishedByKeyword plan to use idx_topic_search_text_trgm:\n" + countPlan);
        assertTrue(countPlan.contains("idx_forum_tag_name_trgm"),
                "Expected countPublishedByKeyword plan to use idx_forum_tag_name_trgm:\n" + countPlan);
        assertNoCorrelatedTagOrModeratorSubPlan(countPlan);

        List<TopicRecord> rows = adapter.searchPublished("zxqv2", 0, 20, anonymous);
        assertEquals(List.of(rareBody), rows.stream().map(TopicRecord::id).toList());
        String searchPlan = capturingJdbc.explainLast();
        assertTrue(searchPlan.contains("idx_topic_title_trgm")
                        && searchPlan.contains("idx_topic_search_text_trgm")
                        && searchPlan.contains("idx_forum_tag_name_trgm"),
                "Expected searchPublished plan to use all three trigram indexes:\n" + searchPlan);
        assertNoCorrelatedTagOrModeratorSubPlan(searchPlan);
        assertFalse(searchPlan.contains(" on reply ") || searchPlan.contains("idx_forum_reply_topic_author_published"),
                "Expected anonymous searchPublished plan to skip forum.reply probes:\n" + searchPlan);

        List<TopicRecord> replyRows = adapter.searchPublished("zxqv4", 0, 20, replier);
        assertEquals(List.of(rareReplyBody), replyRows.stream().map(TopicRecord::id).toList());
        String replySearchPlan = capturingJdbc.explainLast();
        assertTrue(replySearchPlan.contains("idx_topic_title_trgm")
                        && replySearchPlan.contains("idx_topic_search_text_trgm")
                        && replySearchPlan.contains("idx_forum_tag_name_trgm")
                        && replySearchPlan.contains("idx_forum_reply_topic_author_published"),
                "Expected signed-in REPLY searchPublished plan to use all three trigram indexes and reply partial index:\n"
                        + replySearchPlan);
        assertNoCorrelatedTagOrModeratorSubPlan(replySearchPlan);

        assertEquals(List.of(rareTitle), adapter.searchPublished("zxqv1", 0, 20, anonymous)
                .stream().map(TopicRecord::id).toList());
        assertEquals(List.of(rareTagTopic), adapter.searchPublished("zxqv3", 0, 20, anonymous)
                .stream().map(TopicRecord::id).toList());
    }

    private static void assertNoCorrelatedTagOrModeratorSubPlan(String plan) {
        String[] lines = plan.split("\n");
        boolean inCorrelatedSubPlan = false;
        int subPlanIndent = -1;
        for (String line : lines) {
            int indent = leadingSpaces(line);
            String trimmed = line.trim();
            if (trimmed.startsWith("SubPlan ")) {
                inCorrelatedSubPlan = true;
                subPlanIndent = indent;
                continue;
            }
            if (inCorrelatedSubPlan && indent <= subPlanIndent && !trimmed.isEmpty()) {
                inCorrelatedSubPlan = false;
            }
            if (inCorrelatedSubPlan) {
                assertFalse(trimmed.contains("topic_tag")
                                || trimmed.contains("forum.tag")
                                || trimmed.contains("idx_forum_tag_name_trgm")
                                || trimmed.contains("board_moderator"),
                        "Unexpected correlated tag or moderator SubPlan in EXPLAIN output:\n" + plan);
            }
        }
    }

    private static int leadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private void assertUnionKeywordStructure(String sql, SqlParameterSource params, int tokenCount) {
        int whereStart = sql.indexOf("WHERE t.status = 'PUBLISHED'");
        assertTrue(whereStart >= 0, "Expected outer WHERE clause in SQL:\n" + sql);
        String whereAndAfter = sql.substring(whereStart);
        assertFalse(whereAndAfter.contains("OR EXISTS (SELECT 1 FROM forum.topic_tag"),
                "Expected keyword WHERE filter to replace correlated OR EXISTS with UNION:\n" + whereAndAfter);
        assertFalse(whereAndAfter.contains("bm.board_id = "),
                "Expected board_moderator check to be decorrelated:\n" + whereAndAfter);
        for (int i = 0; i < tokenCount; i++) {
            String param = ":fkw_" + i;
            assertTrue(params.hasValue("fkw_" + i), "Missing parameter fkw_" + i);
            assertTrue(whereAndAfter.contains("t.id IN (SELECT matched.id FROM forum.topic matched"
                            + " WHERE matched.status = 'PUBLISHED' AND matched.title ILIKE " + param + " ESCAPE '\\' UNION "),
                    "Expected title UNION branch for " + param + ":\n" + whereAndAfter);
            assertTrue(whereAndAfter.contains("SELECT matched.id FROM forum.topic matched"
                            + " WHERE matched.status = 'PUBLISHED' AND matched.search_text ILIKE " + param + " ESCAPE '\\' AND "),
                    "Expected body-access-gated search_text UNION branch for " + param + ":\n" + whereAndAfter);
            assertTrue(whereAndAfter.contains("matched.author_id = :viewerId")
                            && whereAndAfter.contains("matched.board_id = ANY(ARRAY("
                                    + "SELECT bm.board_id FROM forum.board_moderator bm WHERE bm.user_id = :viewerId))")
                            && whereAndAfter.contains("matched.view_access = 'PUBLIC'")
                            && whereAndAfter.contains("matched.view_access = 'REPLY' AND CAST(:viewerId AS bigint) IS NOT NULL")
                            && whereAndAfter.contains("r.topic_id = matched.id"),
                    "Expected SEARCH_BODY_ACCESS rewritten for alias matched:\n" + whereAndAfter);
            assertTrue(whereAndAfter.contains("UNION SELECT tt.topic_id FROM forum.topic_tag tt"
                            + " JOIN forum.tag tg ON tg.id = tt.tag_id WHERE tg.name ILIKE " + param + " ESCAPE '\\')"),
                    "Expected tag UNION branch for " + param + ":\n" + whereAndAfter);
        }
    }

    private void assertSearchAndCount(String keyword, ForumSearchViewer viewer, List<Long> expectedIds) {
        long count = adapter.countPublishedByKeyword(keyword, viewer);
        List<Long> actualIds = adapter.searchPublished(keyword, 0, 50, viewer)
                .stream().map(TopicRecord::id).toList();
        assertEquals(expectedIds.size(), count, "Count mismatch for viewer=" + viewer);
        assertEquals(expectedIds.size(), actualIds.size(), "Result size mismatch for viewer=" + viewer);
        assertTrue(actualIds.containsAll(expectedIds),
                "Expected ids " + expectedIds + " but got " + actualIds + " for viewer=" + viewer);
    }

    private void seedUser(long id, String prefix) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, prefix + id);
    }

    private long seedTopic(String title, String searchText, String viewAccess, String status) {
        return jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text,
                                         view_access, status, published_at)
                VALUES (?, ?, 'DISCUSSION', ?, '<p>' || ? || '</p>', ?, ?, ?,
                        CASE WHEN ? = 'PUBLISHED' THEN CURRENT_TIMESTAMP END)
                RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID, title, searchText, searchText, viewAccess, status, status);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.topic_tag WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", BOARD_ID);
        jdbc.update("DELETE FROM forum.tag WHERE id IN (?, ?, ?) OR id BETWEEN 9611001 AND 9614000",
                TAG_ALPHA_ID, TAG_BETA_ID, SUBJECT_GAMMA_ID);
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", BOARD_ID);
        jdbc.update("DELETE FROM forum.board_moderator WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?, ?, ?, ?)",
                AUTHOR_ID, MEMBER_ID, VIP_ID, REPLIER_ID, BOARD_MOD_ID, GLOBAL_MOD_ID);
    }

    private static final class CapturingNamedJdbc extends NamedParameterJdbcTemplate {
        private String lastSql;
        private SqlParameterSource lastParams;

        private CapturingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            return super.query(sql, paramSource, rowMapper);
        }

        @Override
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, Class<T> requiredType) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            return super.queryForObject(sql, paramSource, requiredType);
        }

        private String explainLast() {
            List<String> lines = super.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + lastSql, lastParams, String.class);
            return String.join("\n", lines);
        }
    }
}
