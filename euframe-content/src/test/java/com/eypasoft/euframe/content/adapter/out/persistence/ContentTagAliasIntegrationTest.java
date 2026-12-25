package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.application.command.ContentTagAdministrationService;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Locale;
import java.util.Map;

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
