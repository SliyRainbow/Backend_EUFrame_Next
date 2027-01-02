package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.application.command.ContentTagAdministrationService;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.api.ManageContentTagsUseCase.TagFilter;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 标签同义词在真 PostgreSQL 上：合并时改挂作品（已挂着的保留原位置）、旧别名改指向不成链、按用量列表、
 * 撤销只停止替换，以及作品写入时把别名换成规范标签并去重。
 */
class ContentTagAliasIntegrationTest {
    private static final String PREFIX = "别名集成·";
    private static final long AUTHOR = 9_780_001L;
    private static final long OPERATOR = 9_780_002L;

    private static final long PONY = 9_780_101L;
    private static final long TWILIGHT = 9_780_102L;
    private static final long FUNNY = 9_780_103L;
    private static final long TS = 9_780_104L;
    private static final long PERCENT = 9_780_105L;
    /** 不存在的标签 */
    private static final long MISSING = 9_780_999L;

    /** 「紫悦」「搞笑」 */
    private static final long W1 = 9_780_201L;
    /** 「暮光闪闪」「紫悦」：两个都挂着 */
    private static final long W2 = 9_780_202L;
    /** 「紫悦」 */
    private static final long W3 = 9_780_203L;
    /** 没有标签，给写入用 */
    private static final long W4 = 9_780_204L;

    private JdbcTemplate jdbc;
    private JdbcContentTagAdapter tags;
    private ContentTagAdministrationService administration;
    private JdbcArticleTagWriter writer;
    private JdbcContentSearchReader searchReader;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
        tags = new JdbcContentTagAdapter(named);
        administration = new ContentTagAdministrationService(tags);
        writer = new JdbcArticleTagWriter(named);
        searchReader = new JdbcContentSearchReader(named, ContentPolicyTestFixture.allowingReads());
        cleanup();
        user(AUTHOR);
        user(OPERATOR);
        tag(PONY, "暮光闪闪");
        tag(TWILIGHT, "紫悦");
        tag(FUNNY, "搞笑");
        tag(TS, "TS");
        tag(PERCENT, "100%_真");
        article(W1, TWILIGHT, FUNNY);
        article(W2, PONY, TWILIGHT);
        article(W3, TWILIGHT);
        article(W4);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void mergingMovesTheWorksKeepsExistingPositionsAndRepointsOlderAliases() {
        // 「TS」早先并进了「紫悦」；现在「紫悦」自己并进「暮光闪闪」
        tags.saveAlias(TS, TWILIGHT, OPERATOR);

        ContentTagView.AliasResult result = administration.alias(TWILIGHT, PONY, OPERATOR);

        assertThat(result.movedArticles()).isEqualTo(3);
        assertThat(result.canonical()).isEqualTo(new ContentTagView.TagRef(PONY, PREFIX + "暮光闪闪"));
        assertThat(tagsOf(W1)).containsExactly(PONY, FUNNY);
        // W2 本来就挂着「暮光闪闪」：保留它原来的位置，不重复挂
        assertThat(tagsOf(W2)).containsExactly(PONY);
        assertThat(tagsOf(W3)).containsExactly(PONY);
        assertThat(tags.aliasesOf(PONY)).extracting(ContentTagView.TagRef::id).containsExactly(TS, TWILIGHT);
        assertThat(tags.canonicalTags(List.of(TWILIGHT, TS, PONY, FUNNY, MISSING))).containsOnly(
                Map.entry(TWILIGHT, new ContentTagView.TagRef(PONY, PREFIX + "暮光闪闪")),
                Map.entry(TS, new ContentTagView.TagRef(PONY, PREFIX + "暮光闪闪")),
                Map.entry(PONY, new ContentTagView.TagRef(PONY, PREFIX + "暮光闪闪")),
                Map.entry(FUNNY, new ContentTagView.TagRef(FUNNY, PREFIX + "搞笑")));
    }

    @Test
    void refusesMergesThatWouldBuildAChainOrPointNowhere() {
        administration.alias(TWILIGHT, PONY, OPERATOR);

        assertThatThrownBy(() -> administration.alias(FUNNY, TWILIGHT, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(409));
        assertThatThrownBy(() -> administration.alias(FUNNY, FUNNY, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> administration.alias(FUNNY, MISSING, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(404));
        assertThat(tagsOf(W1)).containsExactly(PONY, FUNNY);
    }

    @Test
    void listsTagsByUsageWithTheirAliasStateAndMatchesKeywordsLiterally() {
        administration.alias(TWILIGHT, PONY, OPERATOR);

        PageResult<ContentTagView.TagSummary> page = administration.listTags(PREFIX, 1, 10);

        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(page.content()).extracting(ContentTagView.TagSummary::id).startsWith(PONY, FUNNY);
        ContentTagView.TagSummary pony = page.content().getFirst();
        assertThat(pony.usageCount()).isEqualTo(3);
        assertThat(pony.aliasCount()).isEqualTo(1);
        assertThat(pony.canonical()).isNull();
        ContentTagView.TagSummary twilight = page.content().stream().filter(tag -> tag.id() == TWILIGHT).findFirst().orElseThrow();
        assertThat(twilight.usageCount()).isZero();
        assertThat(twilight.canonical()).isEqualTo(new ContentTagView.TagRef(PONY, PREFIX + "暮光闪闪"));
        // % 和 _ 按字面匹配，不当通配符
        assertThat(administration.listTags("%_", 1, 10).content()).extracting(ContentTagView.TagSummary::id)
                .containsExactly(PERCENT);
    }

    @Test
    void removingAnAliasOnlyStopsTheReplacement() {
        administration.alias(TWILIGHT, PONY, OPERATOR);

        administration.removeAlias(TWILIGHT);

        assertThat(tags.canonicalTags(List.of(TWILIGHT)))
                .containsExactly(Map.entry(TWILIGHT, new ContentTagView.TagRef(TWILIGHT, PREFIX + "紫悦")));
        // 已经改挂的作品不改回去
        assertThat(tagsOf(W3)).containsExactly(PONY);
    }

    @Test
    void writingTagsSwapsAliasesForTheirCanonicalTagAndDropsTheDuplicates() {
        administration.alias(TWILIGHT, PONY, OPERATOR);

        writer.write(W4, List.of(PREFIX + "紫悦", PREFIX + "暮光闪闪", PREFIX + "新标签", PREFIX + "搞笑"));

        Long created = jdbc.queryForObject("SELECT id FROM content.tag WHERE name = ?", Long.class, PREFIX + "新标签");
        // 位置按填写顺序连续编号，换完重复的那个不占位
        assertThat(jdbc.queryForList("""
                SELECT tag_id FROM content.article_tag WHERE article_id = ? ORDER BY position
                """, Long.class, W4)).containsExactly(PONY, created, FUNNY);
        assertThat(jdbc.queryForList("SELECT position FROM content.article_tag WHERE article_id = ? ORDER BY position",
                Integer.class, W4)).containsExactly(0, 1, 2);
    }

    @Test
    void addsNewSynonymPhraseDirectlyExcludesRejectedPairsAndExpandsMultiWordSearchWithTitlePriority() {
        // 1. 直接添加从未出现过的检索同义词词条「Twilight Sparkle」到规范标签「暮光闪闪」
        ContentTagView.AliasResult created = administration.addAliasByName(PONY, PREFIX + "Twilight Sparkle", OPERATOR);
        assertThat(created.canonical().id()).isEqualTo(PONY);
        assertThat(created.movedArticles()).isZero();
        assertThat(tags.aliasesOf(PONY)).extracting(ContentTagView.TagRef::name).contains(PREFIX + "Twilight Sparkle");

        // 2. 排除一对标签后，排除表按 (lowId, highId) 落库且幂等
        administration.excludeCandidatePair(FUNNY, PONY, OPERATOR);
        assertThat(tags.loadExcludedPairs()).anyMatch(pair -> pair.lowId() == PONY && pair.highId() == FUNNY);

        // 3. 验证关系型检索：多词切分 + 同义词扩展 + 标题相关性高于纯正文命中
        jdbc.update("UPDATE content.article SET title = ?, search_text = ? WHERE id = ?",
                "一部很长的小说", "一部很长的小说\n\n正文中顺带提到了" + PREFIX + "暮光闪闪 和同人音乐", W1);
        jdbc.update("UPDATE content.article SET title = ?, search_text = ? WHERE id = ?",
                PREFIX + "暮光闪闪 同人音乐精选", PREFIX + "暮光闪闪 同人音乐精选\n\n", W4);
        // W1 更新时间更晚，但 W4 标题直接命中，相关性评分应让 W4 排在 W1 前面；且用刚绑定的英文同义词 + 空格多词也能召回
        PageResult<ContentSearchReader.SearchRow> page = searchReader.search(
                PREFIX + "Twilight Sparkle 同人音乐", null, new PageWindow(0, 10), false, ContentRating.GENERAL);
        assertThat(page.content()).extracting(ContentSearchReader.SearchRow::id).containsExactly(W4, W1);
    }

    @Test
    void maintainsUsageCountAcrossArticleTagInsertsUpdatesDeletesAndMoveArticles() {
        assertThat(usageCountOf(TWILIGHT)).isEqualTo(3);
        assertThat(usageCountOf(PONY)).isEqualTo(1);
        assertThat(usageCountOf(FUNNY)).isEqualTo(1);
        assertThat(usageCountOf(TS)).isZero();
        assertThat(usageCountOf(PERCENT)).isZero();

        // Direct insert on content.article_tag
        jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 0)", W4, FUNNY);
        assertThat(usageCountOf(FUNNY)).isEqualTo(2);

        // UPDATE tag_id in ascending order (FUNNY < PERCENT)
        jdbc.update("UPDATE content.article_tag SET tag_id = ? WHERE article_id = ? AND tag_id = ?",
                PERCENT, W4, FUNNY);
        assertThat(usageCountOf(FUNNY)).isEqualTo(1);
        assertThat(usageCountOf(PERCENT)).isEqualTo(1);

        // UPDATE tag_id in descending order (PERCENT > PONY)
        jdbc.update("UPDATE content.article_tag SET tag_id = ? WHERE article_id = ? AND tag_id = ?",
                PONY, W4, PERCENT);
        assertThat(usageCountOf(PERCENT)).isZero();
        assertThat(usageCountOf(PONY)).isEqualTo(2);

        // Direct delete on content.article_tag
        jdbc.update("DELETE FROM content.article_tag WHERE article_id = ? AND tag_id = ?", W4, PONY);
        assertThat(usageCountOf(PONY)).isEqualTo(1);

        // moveArticles with overlap on W2 (already has PONY -> ON CONFLICT DO NOTHING)
        int moved = tags.moveArticles(TWILIGHT, PONY);
        assertThat(moved).isEqualTo(3);
        assertThat(usageCountOf(TWILIGHT)).isZero();
        assertThat(usageCountOf(PONY)).isEqualTo(3);

        // Cascade delete from content.article decrements usage_count
        jdbc.update("DELETE FROM content.article WHERE id = ?", W3);
        assertThat(usageCountOf(PONY)).isEqualTo(2);

        // Verify find and loadCandidatePool reflect maintained counts and exact ordering (usage_count DESC, id ASC)
        PageResult<ContentTagView.TagSummary> page = tags.find(
                PREFIX, TagFilter.ALL, List.of(PONY, TWILIGHT, FUNNY, TS, PERCENT), new PageWindow(0, 10));
        assertThat(page.content())
                .extracting(ContentTagView.TagSummary::id, ContentTagView.TagSummary::usageCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(PONY, 2),
                        org.assertj.core.groups.Tuple.tuple(FUNNY, 1),
                        org.assertj.core.groups.Tuple.tuple(TWILIGHT, 0),
                        org.assertj.core.groups.Tuple.tuple(TS, 0),
                        org.assertj.core.groups.Tuple.tuple(PERCENT, 0));

        List<ContentTagView.TagSummary> pool = tags.loadCandidatePool(100);
        Map<Long, Integer> poolUsage = pool.stream()
                .filter(summary -> List.of(PONY, TWILIGHT, FUNNY, TS, PERCENT).contains(summary.id()))
                .collect(java.util.stream.Collectors.toMap(
                        ContentTagView.TagSummary::id, ContentTagView.TagSummary::usageCount));
        assertThat(poolUsage).containsOnly(
                Map.entry(PONY, 2),
                Map.entry(FUNNY, 1),
                Map.entry(TWILIGHT, 0),
                Map.entry(TS, 0),
                Map.entry(PERCENT, 0));
    }

    @Test
    void maintainsAliasCountAcrossSaveAliasUpsertRepointAliasesAndDeleteAlias() {
        // Fresh insert via saveAlias
        tags.saveAlias(TS, PERCENT, OPERATOR);
        assertThat(aliasCountOf(PERCENT)).isEqualTo(1);
        assertThat(aliasCountOf(PONY)).isZero();

        // Idempotent upsert with same canonical_tag_id must not double-count
        tags.saveAlias(TS, PERCENT, OPERATOR);
        assertThat(aliasCountOf(PERCENT)).isEqualTo(1);

        // Upsert switching canonical_tag_id in descending order (PERCENT > PONY)
        tags.saveAlias(TS, PONY, OPERATOR);
        assertThat(aliasCountOf(PERCENT)).isZero();
        assertThat(aliasCountOf(PONY)).isEqualTo(1);

        // Upsert switching canonical_tag_id in ascending order (PONY < FUNNY)
        tags.saveAlias(TS, FUNNY, OPERATOR);
        assertThat(aliasCountOf(PONY)).isZero();
        assertThat(aliasCountOf(FUNNY)).isEqualTo(1);

        // Add second alias to FUNNY, then repointAliases in descending order (FUNNY > PONY)
        tags.saveAlias(PERCENT, FUNNY, OPERATOR);
        assertThat(aliasCountOf(FUNNY)).isEqualTo(2);

        tags.repointAliases(FUNNY, PONY);
        assertThat(aliasCountOf(FUNNY)).isZero();
        assertThat(aliasCountOf(PONY)).isEqualTo(2);

        // Verify TagFilter.WITH_ALIASES and TagFilter.ALIASED
        PageResult<ContentTagView.TagSummary> withAliases = tags.find(
                PREFIX, TagFilter.WITH_ALIASES, null, new PageWindow(0, 10));
        assertThat(withAliases.content())
                .extracting(ContentTagView.TagSummary::id, ContentTagView.TagSummary::aliasCount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(PONY, 2));

        PageResult<ContentTagView.TagSummary> aliased = tags.find(
                PREFIX, TagFilter.ALIASED, null, new PageWindow(0, 10));
        assertThat(aliased.content())
                .extracting(ContentTagView.TagSummary::id)
                .containsExactly(TS, PERCENT);

        // repointAliases in ascending order (PONY < FUNNY)
        tags.repointAliases(PONY, FUNNY);
        assertThat(aliasCountOf(PONY)).isZero();
        assertThat(aliasCountOf(FUNNY)).isEqualTo(2);

        // deleteAlias decrements canonical alias_count
        tags.deleteAlias(TS);
        assertThat(aliasCountOf(FUNNY)).isEqualTo(1);
        tags.deleteAlias(PERCENT);
        assertThat(aliasCountOf(FUNNY)).isZero();
    }

    @Test
    void unfilteredFindAndCandidatePoolUseMaintainedCountsIndexWithoutScanningArticleTag() {
        jdbc.execute("ANALYZE content.tag");
        jdbc.execute("ANALYZE content.tag_alias");

        List<String> findAllPlan = jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<List<String>>) conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try (var stmt = conn.createStatement()) {
                stmt.execute("SET LOCAL enable_seqscan = off");
                stmt.execute("SET LOCAL enable_sort = off");
                try (var rs = stmt.executeQuery("""
                        EXPLAIN (FORMAT TEXT)
                        SELECT t.id, t.name, t.usage_count,
                               alias.canonical_tag_id, canonical.name AS canonical_name,
                               t.alias_count
                        FROM content.tag t
                        LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
                        LEFT JOIN content.tag canonical ON canonical.id = alias.canonical_tag_id
                        ORDER BY t.usage_count DESC, t.id ASC
                        LIMIT 10 OFFSET 0
                        """)) {
                    List<String> lines = new java.util.ArrayList<>();
                    while (rs.next()) lines.add(rs.getString(1));
                    return lines;
                }
            } finally {
                conn.rollback();
                conn.setAutoCommit(previousAutoCommit);
            }
        });
        assertThat(String.join("\n", findAllPlan))
                .contains("idx_content_tag_usage_id")
                .doesNotContain("article_tag");

        List<String> candidatePoolPlan = jdbc.execute(
                (org.springframework.jdbc.core.ConnectionCallback<List<String>>) conn -> {
                    boolean previousAutoCommit = conn.getAutoCommit();
                    conn.setAutoCommit(false);
                    try (var stmt = conn.createStatement()) {
                        stmt.execute("SET LOCAL enable_seqscan = off");
                        stmt.execute("SET LOCAL enable_sort = off");
                        try (var rs = stmt.executeQuery("""
                                EXPLAIN (FORMAT TEXT)
                                SELECT t.id, t.name, t.usage_count, t.alias_count
                                FROM content.tag t
                                LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
                                WHERE alias.tag_id IS NULL
                                ORDER BY t.usage_count DESC, t.id ASC
                                LIMIT 10
                                """)) {
                            List<String> lines = new java.util.ArrayList<>();
                            while (rs.next()) lines.add(rs.getString(1));
                            return lines;
                        }
                    } finally {
                        conn.rollback();
                        conn.setAutoCommit(previousAutoCommit);
                    }
                });
        assertThat(String.join("\n", candidatePoolPlan))
                .contains("idx_content_tag_usage_id")
                .doesNotContain("article_tag");
    }

    @Test
    void keywordSearchMatchesCanonicalAndAliasWithFiltersOnlyTagIdsAndWildcardEscaping() {
        // 紫悦 -> 暮光闪闪，100%_真 -> 暮光闪闪，TS -> 搞笑
        administration.alias(TWILIGHT, PONY, OPERATOR);
        administration.alias(PERCENT, PONY, OPERATOR);
        administration.alias(TS, FUNNY, OPERATOR);

        // 1. Canonical match: searching for "暮光" matches only canonical PONY
        PageResult<ContentTagView.TagSummary> canonicalMatch = tags.find(
                "暮光", TagFilter.ALL, null, new PageWindow(0, 10));
        assertThat(canonicalMatch.totalElements()).isEqualTo(1);
        assertThat(canonicalMatch.content()).extracting(ContentTagView.TagSummary::id).containsExactly(PONY);

        // 2. Alias match (case-insensitive): searching for "ts" matches canonical FUNNY and alias TS
        PageResult<ContentTagView.TagSummary> aliasMatch = tags.find(
                "ts", TagFilter.ALL, null, new PageWindow(0, 10));
        assertThat(aliasMatch.totalElements()).isEqualTo(2);
        assertThat(aliasMatch.content()).extracting(ContentTagView.TagSummary::id).containsExactly(FUNNY, TS);

        // 3. When both canonical and alias match the keyword (PREFIX), canonical is not duplicated
        PageResult<ContentTagView.TagSummary> bothMatch = tags.find(
                PREFIX, TagFilter.ALL, null, new PageWindow(0, 10));
        assertThat(bothMatch.totalElements()).isEqualTo(5);
        assertThat(bothMatch.content()).extracting(ContentTagView.TagSummary::id)
                .containsExactly(PONY, FUNNY, TWILIGHT, TS, PERCENT);

        // 4. TagFilter.WITH_ALIASES combined with alias keyword returns only the canonical tag
        PageResult<ContentTagView.TagSummary> withAliases = tags.find(
                "紫悦", TagFilter.WITH_ALIASES, null, new PageWindow(0, 10));
        assertThat(withAliases.totalElements()).isEqualTo(1);
        assertThat(withAliases.content()).extracting(ContentTagView.TagSummary::id).containsExactly(PONY);

        // 5. TagFilter.ALIASED combined with alias keyword returns only the alias tag
        PageResult<ContentTagView.TagSummary> aliased = tags.find(
                "紫悦", TagFilter.ALIASED, null, new PageWindow(0, 10));
        assertThat(aliased.totalElements()).isEqualTo(1);
        assertThat(aliased.content()).extracting(ContentTagView.TagSummary::id).containsExactly(TWILIGHT);

        // 6. onlyTagIds restricts results to the specified tag IDs
        PageResult<ContentTagView.TagSummary> restricted = tags.find(
                "紫悦", TagFilter.ALL, List.of(PONY, FUNNY), new PageWindow(0, 10));
        assertThat(restricted.totalElements()).isEqualTo(1);
        assertThat(restricted.content()).extracting(ContentTagView.TagSummary::id).containsExactly(PONY);

        // 7. Wildcard escaping on alias name ("%_" matches PERCENT and its canonical PONY, not other tags)
        PageResult<ContentTagView.TagSummary> wildcardMatch = tags.find(
                "%_", TagFilter.ALL, null, new PageWindow(0, 10));
        assertThat(wildcardMatch.totalElements()).isEqualTo(2);
        assertThat(wildcardMatch.content()).extracting(ContentTagView.TagSummary::id).containsExactly(PONY, PERCENT);
    }

    @Test
    void partialFirstPageShortCircuitsCountQueryWhileFullAndLaterPagesStillCount() {
        AtomicInteger countQueries = new AtomicInteger();
        NamedParameterJdbcTemplate countingJdbc = new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()) {
            @Override
            public <T> T queryForObject(String sql, SqlParameterSource paramSource, Class<T> requiredType) {
                countQueries.incrementAndGet();
                return super.queryForObject(sql, paramSource, requiredType);
            }
        };
        JdbcContentTagAdapter countingAdapter = new JdbcContentTagAdapter(countingJdbc);

        // Partial first page (5 items < page size 10): skips countSql
        PageResult<ContentTagView.TagSummary> partialFirst = countingAdapter.find(
                PREFIX, TagFilter.ALL, null, new PageWindow(0, 10));
        assertThat(partialFirst.content()).hasSize(5);
        assertThat(partialFirst.totalElements()).isEqualTo(5);
        assertThat(countQueries.get()).isZero();

        // Empty first page (0 items < page size 10): skips countSql
        PageResult<ContentTagView.TagSummary> emptyFirst = countingAdapter.find(
                PREFIX + "不存在的标签", TagFilter.ALL, null, new PageWindow(0, 10));
        assertThat(emptyFirst.content()).isEmpty();
        assertThat(emptyFirst.totalElements()).isZero();
        assertThat(countQueries.get()).isZero();

        // Full first page (2 items == page size 2): executes countSql
        PageResult<ContentTagView.TagSummary> fullFirst = countingAdapter.find(
                PREFIX, TagFilter.ALL, null, new PageWindow(0, 2));
        assertThat(fullFirst.content()).hasSize(2);
        assertThat(fullFirst.totalElements()).isEqualTo(5);
        assertThat(countQueries.get()).isEqualTo(1);

        // Non-zero offset page (offset 3, 2 items < page size 3): executes countSql
        PageResult<ContentTagView.TagSummary> secondPage = countingAdapter.find(
                PREFIX, TagFilter.ALL, null, new PageWindow(1, 3));
        assertThat(secondPage.content()).hasSize(2);
        assertThat(secondPage.totalElements()).isEqualTo(5);
        assertThat(countQueries.get()).isEqualTo(2);
    }

    @Test
    void keywordUnionQueryUsesTrigramIndexWithoutCorrelatedSubPlan() {
        administration.alias(TWILIGHT, PONY, OPERATOR);
        jdbc.update("""
                INSERT INTO content.tag (id, name, normalized_name)
                SELECT 9781000 + g, ? || 'trgm-noise-' || lpad(g::text, 5, '0'),
                       lower(? || 'trgm-noise-' || lpad(g::text, 5, '0'))
                FROM generate_series(1, 3000) g
                """, PREFIX, PREFIX);
        jdbc.execute("VACUUM ANALYZE content.tag");
        jdbc.execute("VACUUM ANALYZE content.tag_alias");

        AtomicReference<String> capturedSql = new AtomicReference<>();
        AtomicReference<SqlParameterSource> capturedParams = new AtomicReference<>();
        NamedParameterJdbcTemplate capturingJdbc = new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()) {
            @Override
            public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
                capturedSql.set(sql);
                capturedParams.set(paramSource);
                return super.query(sql, paramSource, rowMapper);
            }
        };
        JdbcContentTagAdapter capturingAdapter = new JdbcContentTagAdapter(capturingJdbc);
        capturingAdapter.find("zxqv-rare", TagFilter.ALL, null, new PageWindow(0, 10));

        List<String> planLines = capturingJdbc.queryForList(
                "EXPLAIN (FORMAT TEXT) " + capturedSql.get(), capturedParams.get(), String.class);
        String plan = String.join("\n", planLines);
        assertThat(plan)
                .contains("idx_content_tag_name_trgm")
                .doesNotContain("SubPlan");
    }

    private int usageCountOf(long tagId) {
        Integer count = jdbc.queryForObject("SELECT usage_count FROM content.tag WHERE id = ?", Integer.class, tagId);
        return count == null ? -1 : count;
    }

    private int aliasCountOf(long tagId) {
        Integer count = jdbc.queryForObject("SELECT alias_count FROM content.tag WHERE id = ?", Integer.class, tagId);
        return count == null ? -1 : count;
    }

    private List<Long> tagsOf(long articleId) {
        return jdbc.queryForList("SELECT tag_id FROM content.article_tag WHERE article_id = ? ORDER BY position, tag_id",
                Long.class, articleId);
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "tag-alias-" + id);
    }

    /** 与写入路径同一种规范化（小写），写入时才能按名字找到它。 */
    private void tag(long id, String name) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                id, PREFIX + name, (PREFIX + name).toLowerCase(Locale.ROOT));
    }

    private void article(long id, long... tagIds) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Tag alias integration', '', CURRENT_TIMESTAMP)
                """, id, AUTHOR);
        for (int position = 0; position < tagIds.length; position++) {
            jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, ?)",
                    id, tagIds[position], position);
        }
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR);
        // 规范标签被别名引用时不许删（ON DELETE RESTRICT）：先删别名行
        jdbc.update("""
                DELETE FROM content.tag_alias
                WHERE tag_id IN (SELECT id FROM content.tag WHERE name LIKE ?)
                   OR canonical_tag_id IN (SELECT id FROM content.tag WHERE name LIKE ?)
                """, PREFIX + "%", PREFIX + "%");
        jdbc.update("DELETE FROM content.tag WHERE name LIKE ?", PREFIX + "%");
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR, OPERATOR);
    }
}
