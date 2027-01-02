package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link JdbcArticleTagWriter} 批量写入集成测试：多标签 upsert、大小写规范化与保留、
 * 别名规范化与同规范去重、空/空白输入跳过，以及与标签数量无关的恒定查询次数。
 */
class JdbcArticleTagWriterIntegrationTest {
    private static final String PREFIX = "tag-writer-it-";
    private static final long AUTHOR = 9_785_001L;
    private static final long OPERATOR = 9_785_002L;

    private static final long CANONICAL_TAG = 9_785_101L;
    private static final long ALIAS_ONE = 9_785_102L;
    private static final long ALIAS_TWO = 9_785_103L;
    private static final long EXISTING_MIXED_CASE = 9_785_104L;

    private static final long ARTICLE_1 = 9_785_201L;
    private static final long ARTICLE_2 = 9_785_202L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcArticleTagWriter writer;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        writer = new JdbcArticleTagWriter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        user(AUTHOR);
        user(OPERATOR);
        tag(CANONICAL_TAG, PREFIX + "Canonical");
        tag(ALIAS_ONE, PREFIX + "AliasOne");
        tag(ALIAS_TWO, PREFIX + "AliasTwo");
        tag(EXISTING_MIXED_CASE, PREFIX + "MixedCase");
        alias(ALIAS_ONE, CANONICAL_TAG);
        alias(ALIAS_TWO, CANONICAL_TAG);
        article(ARTICLE_1);
        article(ARTICLE_2);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void upsertsMultipleTagsPreservingExistingDisplayCasingAuthorOrderAndCaseInsensitiveDedup() {
        writer.write(ARTICLE_1, Arrays.asList(
                null,
                "   ",
                PREFIX + "FreshZeta",
                PREFIX + "mixedcase",
                PREFIX + "FreshAlpha",
                PREFIX + "freshzeta",
                PREFIX + "FRESHALPHA"
        ));

        Long freshZetaId = tagIdByNormalized((PREFIX + "FreshZeta").toLowerCase(Locale.ROOT));
        Long freshAlphaId = tagIdByNormalized((PREFIX + "FreshAlpha").toLowerCase(Locale.ROOT));

        // 已有标签保留原有显示大小写，新标签保留首次出现的显示大小写
        assertThat(tagNameById(EXISTING_MIXED_CASE)).isEqualTo(PREFIX + "MixedCase");
        assertThat(tagNameById(freshZetaId)).isEqualTo(PREFIX + "FreshZeta");
        assertThat(tagNameById(freshAlphaId)).isEqualTo(PREFIX + "FreshAlpha");

        // 关联按作者原始填写顺序去重且 position 连续编号
        assertThat(articleTagIds(ARTICLE_1)).containsExactly(freshZetaId, EXISTING_MIXED_CASE, freshAlphaId);
        assertThat(articleTagPositions(ARTICLE_1)).containsExactly(0, 1, 2);
    }

    @Test
    void canonicalizesAliasesAndDeduplicatesWhenMultipleTagsResolveToSameCanonicalId() {
        // 两个不同别名（AliasOne、AliasTwo）与规范标签（Canonical）同时出现，应去重为一个规范标签
        writer.write(ARTICLE_1, List.of(
                PREFIX + "FreshFirst",
                PREFIX + "aliasone",
                PREFIX + "aliastwo",
                PREFIX + "Canonical",
                PREFIX + "FreshLast"
        ));

        Long freshFirstId = tagIdByNormalized((PREFIX + "FreshFirst").toLowerCase(Locale.ROOT));
        Long freshLastId = tagIdByNormalized((PREFIX + "FreshLast").toLowerCase(Locale.ROOT));

        assertThat(articleTagIds(ARTICLE_1)).containsExactly(freshFirstId, CANONICAL_TAG, freshLastId);
        assertThat(articleTagPositions(ARTICLE_1)).containsExactly(0, 1, 2);
    }

    @Test
    void skipsDatabaseCallsForNullEmptyOrBlankTagLists() {
        CountingNamedJdbc counting = new CountingNamedJdbc(dataSource);
        JdbcArticleTagWriter countingWriter = new JdbcArticleTagWriter(counting);

        countingWriter.write(ARTICLE_1, null);
        countingWriter.write(ARTICLE_1, List.of());
        countingWriter.write(ARTICLE_1, Arrays.asList(null, "", "   ", "\t\n"));

        assertThat(counting.totalExecutions()).isZero();
        assertThat(articleTagIds(ARTICLE_1)).isEmpty();
    }

    @Test
    void executesConstantNumberOfQueriesRegardlessOfTagListSize() {
        CountingNamedJdbc singleTagJdbc = new CountingNamedJdbc(dataSource);
        new JdbcArticleTagWriter(singleTagJdbc).write(ARTICLE_1, List.of(PREFIX + "Single"));

        List<String> manyTags = new ArrayList<>();
        manyTags.add(PREFIX + "AliasOne");
        manyTags.add(PREFIX + "AliasTwo");
        for (int i = 0; i < 12; i++) {
            manyTags.add(PREFIX + "BatchTag-" + i);
        }
        CountingNamedJdbc manyTagsJdbc = new CountingNamedJdbc(dataSource);
        new JdbcArticleTagWriter(manyTagsJdbc).write(ARTICLE_2, manyTags);

        // 1 次批量 upsert + 1 次独立批量别名查询 + 1 次 article_tag 批量写入，与标签数量无关
        assertThat(singleTagJdbc.queryCount.get()).isEqualTo(2);
        assertThat(singleTagJdbc.batchUpdateCount.get()).isEqualTo(1);
        assertThat(manyTagsJdbc.queryCount.get()).isEqualTo(2);
        assertThat(manyTagsJdbc.batchUpdateCount.get()).isEqualTo(1);
        assertThat(manyTagsJdbc.totalExecutions()).isEqualTo(singleTagJdbc.totalExecutions());
        assertThat(articleTagIds(ARTICLE_2)).hasSize(13);
    }

    private static final class CountingNamedJdbc extends NamedParameterJdbcTemplate {
        private final AtomicInteger queryCount = new AtomicInteger();
        private final AtomicInteger batchUpdateCount = new AtomicInteger();

        private CountingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public void query(String sql, SqlParameterSource paramSource, RowCallbackHandler rch) {
            queryCount.incrementAndGet();
            super.query(sql, paramSource, rch);
        }

        @Override
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, Class<T> requiredType) {
            queryCount.incrementAndGet();
            return super.queryForObject(sql, paramSource, requiredType);
        }

        @Override
        public <T> List<T> queryForList(String sql, SqlParameterSource paramSource, Class<T> elementType) {
            queryCount.incrementAndGet();
            return super.queryForList(sql, paramSource, elementType);
        }

        @Override
        public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
            batchUpdateCount.incrementAndGet();
            return super.batchUpdate(sql, batchArgs);
        }

        private int totalExecutions() {
            return queryCount.get() + batchUpdateCount.get();
        }
    }

    private Long tagIdByNormalized(String normalized) {
        return jdbc.queryForObject("SELECT id FROM content.tag WHERE normalized_name = ?", Long.class, normalized);
    }

    private String tagNameById(long id) {
        return jdbc.queryForObject("SELECT name FROM content.tag WHERE id = ?", String.class, id);
    }

    private List<Long> articleTagIds(long articleId) {
        return jdbc.queryForList(
                "SELECT tag_id FROM content.article_tag WHERE article_id = ? ORDER BY position",
                Long.class, articleId);
    }

    private List<Integer> articleTagPositions(long articleId) {
        return jdbc.queryForList(
                "SELECT position FROM content.article_tag WHERE article_id = ? ORDER BY position",
                Integer.class, articleId);
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "tag-writer-" + id);
    }

    private void tag(long id, String name) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                id, name, name.toLowerCase(Locale.ROOT));
    }

    private void alias(long tagId, long canonicalTagId) {
        jdbc.update("INSERT INTO content.tag_alias (tag_id, canonical_tag_id, created_by) VALUES (?, ?, ?)",
                tagId, canonicalTagId, OPERATOR);
    }

    private void article(long id) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Tag writer integration', '', CURRENT_TIMESTAMP)
                """, id, AUTHOR);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR);
        jdbc.update("""
                DELETE FROM content.tag_alias
                WHERE tag_id IN (SELECT id FROM content.tag WHERE normalized_name LIKE ?)
                   OR canonical_tag_id IN (SELECT id FROM content.tag WHERE normalized_name LIKE ?)
                """, PREFIX + "%", PREFIX + "%");
        jdbc.update("DELETE FROM content.tag WHERE normalized_name LIKE ?", PREFIX + "%");
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR, OPERATOR);
    }
}
