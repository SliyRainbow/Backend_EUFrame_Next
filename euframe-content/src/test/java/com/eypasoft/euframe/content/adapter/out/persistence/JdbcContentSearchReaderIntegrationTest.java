package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcContentSearchReaderIntegrationTest {
    private static final long AUTHOR_ID = 9_635_001L;
    private static final long VISITOR_ID = 9_635_002L;

    private static final long ARTICLE_TITLE_ONLY = 9_635_101L;
    private static final long ARTICLE_TAG_ONLY = 9_635_102L;
    private static final long ARTICLE_COMBINED = 9_635_103L;
    private static final long ARTICLE_WILDCARD = 9_635_104L;
    private static final long ARTICLE_PRIVATE = 9_635_105L;
    private static final long ARTICLE_UNLISTED = 9_635_106L;

    private static final long TAG_SOLSTICE = 9_635_201L;
    private static final long TAG_COMBINED_PRIMARY = 9_635_202L;
    private static final long TAG_COMBINED_SECONDARY = 9_635_203L;
    private static final long TAG_WILDCARD = 9_635_204L;

    private DataSource rawDataSource;
    private JdbcTemplate jdbc;
    private JdbcContentSearchReader search;
    private long publicCollectionId;
    private long privateCollectionId;

    @BeforeEach
    void setUp() {
        rawDataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(rawDataSource);
        search = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(rawDataSource),
                ContentPolicyTestFixture.allowingReads());
        cleanup();

        user(AUTHOR_ID);
        user(VISITOR_ID);

        article(ARTICLE_TITLE_ONLY, "Aurora Horizon Overture", ArticleType.VIDEO, "PUBLIC", "2026-10-01T00:00:00Z");
        article(ARTICLE_TAG_ONLY, "Quiet Meadow Etude", ArticleType.MUSIC, "PUBLIC", "2026-10-02T00:00:00Z");
        article(ARTICLE_COMBINED, "Solstice Echoes Finale", ArticleType.LITERATURE, "PUBLIC", "2026-10-03T00:00:00Z");
        article(ARTICLE_WILDCARD, "Literal 50%_\\Backslash Title", ArticleType.VIDEO, "PUBLIC", "2026-10-04T00:00:00Z");
        article(ARTICLE_PRIVATE, "Solstice Private Draft", ArticleType.VIDEO, "PRIVATE", "2026-10-05T00:00:00Z");
        article(ARTICLE_UNLISTED, "Solstice Unlisted Preview", ArticleType.VIDEO, "UNLISTED", "2026-10-06T00:00:00Z");

        tag(TAG_SOLSTICE, "SolsticeSuite", "solsticesuite");
        tag(TAG_COMBINED_PRIMARY, "SolsticeLore", "solsticelore");
        tag(TAG_COMBINED_SECONDARY, "SolsticeNotes", "solsticenotes");
        tag(TAG_WILDCARD, "100%_\\Mix", "100%_\\mix");

        attachTag(ARTICLE_TAG_ONLY, TAG_SOLSTICE, 0);
        attachTag(ARTICLE_COMBINED, TAG_COMBINED_PRIMARY, 0);
        attachTag(ARTICLE_COMBINED, TAG_COMBINED_SECONDARY, 1);
        attachTag(ARTICLE_WILDCARD, TAG_WILDCARD, 0);
        attachTag(ARTICLE_PRIVATE, TAG_SOLSTICE, 0);
        attachTag(ARTICLE_UNLISTED, TAG_SOLSTICE, 0);

        publicCollectionId = collection(AUTHOR_ID, "Public Favorites", "PUBLIC");
        privateCollectionId = collection(AUTHOR_ID, "Private Favorites", "PRIVATE");

        collect(publicCollectionId, ARTICLE_TITLE_ONLY, "2026-10-10T00:00:00Z");
        collect(publicCollectionId, ARTICLE_TAG_ONLY, "2026-10-11T00:00:00Z");
        collect(publicCollectionId, ARTICLE_COMBINED, "2026-10-12T00:00:00Z");
        collect(publicCollectionId, ARTICLE_WILDCARD, "2026-10-13T00:00:00Z");
        collect(privateCollectionId, ARTICLE_COMBINED, "2026-10-14T00:00:00Z");
        collect(privateCollectionId, ARTICLE_PRIVATE, "2026-10-15T00:00:00Z");
        collect(privateCollectionId, ARTICLE_UNLISTED, "2026-10-16T00:00:00Z");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void findByAuthorSupportsTitleOnlyTagOnlyCombinedAndEscapedWildcardSearches() {
        // Title-only match
        var titleOnly = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "horizon",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(titleOnly.totalElements()).isEqualTo(1L);
        assertThat(titleOnly.content()).extracting(row -> row.id()).containsExactly(ARTICLE_TITLE_ONLY);

        // Tag-only match (private article with same tag must stay hidden)
        var tagOnly = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "solsticesuite",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(tagOnly.totalElements()).isEqualTo(1L);
        assertThat(tagOnly.content()).extracting(row -> row.id()).containsExactly(ARTICLE_TAG_ONLY);

        // Combined match: hits both tag-only article and article matching title + multiple tags without duplicates
        var combined = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "solstice",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(combined.totalElements()).isEqualTo(2L);
        assertThat(combined.content()).extracting(row -> row.id())
                .containsExactly(ARTICLE_COMBINED, ARTICLE_TAG_ONLY);

        // Combined type + keyword narrows to matching type
        var combinedWithType = search.findByAuthor(AUTHOR_ID, ArticleType.LITERATURE, AuthorWorkSort.LATEST, "solstice",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(combinedWithType.totalElements()).isEqualTo(1L);
        assertThat(combinedWithType.content()).extracting(row -> row.id()).containsExactly(ARTICLE_COMBINED);

        // Escaped wildcards (%, _, \) in tag match literally
        var wildcardTag = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "100%_\\Mix",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardTag.totalElements()).isEqualTo(1L);
        assertThat(wildcardTag.content()).extracting(row -> row.id()).containsExactly(ARTICLE_WILDCARD);

        // Escaped wildcards (%, _, \) in title match literally
        var wildcardTitle = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "50%_\\Backslash",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardTitle.totalElements()).isEqualTo(1L);
        assertThat(wildcardTitle.content()).extracting(row -> row.id()).containsExactly(ARTICLE_WILDCARD);

        // Unescaped wildcard characters do not act as SQL LIKE wildcards
        var wildcardNotPattern = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "Aurora%Overture",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardNotPattern.totalElements()).isZero();
        assertThat(wildcardNotPattern.content()).isEmpty();

        var underscoreNotPattern = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "Solstice_uite",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(underscoreNotPattern.totalElements()).isZero();
        assertThat(underscoreNotPattern.content()).isEmpty();
    }

    @Test
    void findFavoritesSupportsTitleOnlyTagOnlyCombinedEscapedWildcardsAndVisibility() {
        // Title-only match
        var titleOnly = search.findFavorites(AUTHOR_ID, VISITOR_ID, null, null, "horizon",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(titleOnly.totalElements()).isEqualTo(1L);
        assertThat(titleOnly.content()).extracting(row -> row.id()).containsExactly(ARTICLE_TITLE_ONLY);

        // Tag-only match (visitor cannot see private article even with matching tag)
        var tagOnlyVisitor = search.findFavorites(AUTHOR_ID, VISITOR_ID, null, null, "solsticesuite",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(tagOnlyVisitor.totalElements()).isEqualTo(1L);
        assertThat(tagOnlyVisitor.content()).extracting(row -> row.id()).containsExactly(ARTICLE_TAG_ONLY);

        // Owner sees unlisted article in private collection when searching by tag, while PRIVATE remains hidden
        var tagOnlyOwner = search.findFavorites(AUTHOR_ID, AUTHOR_ID, null, null, "solsticesuite",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(tagOnlyOwner.totalElements()).isEqualTo(2L);
        assertThat(tagOnlyOwner.content()).extracting(row -> row.id())
                .containsExactly(ARTICLE_UNLISTED, ARTICLE_TAG_ONLY);

        // Combined match across title + multi-tag article and tag-only article (deduplicated across collections)
        var combinedVisitor = search.findFavorites(AUTHOR_ID, VISITOR_ID, null, null, "solstice",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(combinedVisitor.totalElements()).isEqualTo(2L);
        assertThat(combinedVisitor.content()).extracting(row -> row.id())
                .containsExactly(ARTICLE_COMBINED, ARTICLE_TAG_ONLY);

        // Combined collection + type + keyword
        var combinedFiltered = search.findFavorites(AUTHOR_ID, VISITOR_ID, publicCollectionId, ArticleType.LITERATURE,
                "solstice", new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(combinedFiltered.totalElements()).isEqualTo(1L);
        assertThat(combinedFiltered.content()).extracting(row -> row.id()).containsExactly(ARTICLE_COMBINED);

        // Escaped wildcards (%, _, \) in tag and title match literally
        var wildcardTag = search.findFavorites(AUTHOR_ID, VISITOR_ID, null, null, "100%_\\Mix",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardTag.totalElements()).isEqualTo(1L);
        assertThat(wildcardTag.content()).extracting(row -> row.id()).containsExactly(ARTICLE_WILDCARD);

        var wildcardTitle = search.findFavorites(AUTHOR_ID, VISITOR_ID, null, null, "50%_\\Backslash",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardTitle.totalElements()).isEqualTo(1L);
        assertThat(wildcardTitle.content()).extracting(row -> row.id()).containsExactly(ARTICLE_WILDCARD);

        var wildcardNotPattern = search.findFavorites(AUTHOR_ID, VISITOR_ID, null, null, "Quiet%Etude",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardNotPattern.totalElements()).isZero();
        assertThat(wildcardNotPattern.content()).isEmpty();
    }

    @Test
    void explainConfirmsInitPlanAndNoCorrelatedSubPlanForAuthorAndFavoriteKeywordSearches() throws Exception {
        String authorPlan = explainQuery(reader -> reader.findByAuthor(
                AUTHOR_ID, null, AuthorWorkSort.LATEST, "solstice",
                new PageWindow(0, 10), ContentRating.GENERAL));
        assertThat(authorPlan)
                .as("findByAuthor EXPLAIN should use an uncorrelated InitPlan for tag array lookup:\n%s", authorPlan)
                .contains("InitPlan");
        assertThat(authorPlan)
                .as("findByAuthor EXPLAIN must not contain a correlated SubPlan:\n%s", authorPlan)
                .doesNotContain("SubPlan");

        String favoritesPlan = explainQuery(reader -> reader.findFavorites(
                AUTHOR_ID, VISITOR_ID, null, null, "solstice",
                new PageWindow(0, 10), ContentRating.GENERAL));
        assertThat(favoritesPlan)
                .as("findFavorites EXPLAIN should use an uncorrelated InitPlan for tag array lookup:\n%s", favoritesPlan)
                .contains("InitPlan");
        assertThat(favoritesPlan)
                .as("findFavorites EXPLAIN must not contain a correlated SubPlan:\n%s", favoritesPlan)
                .doesNotContain("SubPlan");
    }

    private String explainQuery(java.util.function.Consumer<JdbcContentSearchReader> invocation) throws Exception {
        List<String> capturedSql = new ArrayList<>();
        List<Object> capturedArgs = new ArrayList<>();
        DataSource capturing = (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(rawDataSource, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    Object cRes = cMethod.invoke(conn, cArgs);
                                    if ("prepareStatement".equals(cMethod.getName())
                                            && cArgs != null && cArgs.length > 0
                                            && cArgs[0] instanceof String sql
                                            && cRes instanceof PreparedStatement ps) {
                                        capturedSql.add(sql);
                                        return Proxy.newProxyInstance(
                                                PreparedStatement.class.getClassLoader(),
                                                new Class<?>[]{PreparedStatement.class},
                                                (pProxy, pMethod, pArgs) -> {
                                                    if (pMethod.getName().startsWith("set")
                                                            && pArgs != null && pArgs.length >= 2
                                                            && pArgs[0] instanceof Integer idx) {
                                                        while (capturedArgs.size() < idx) {
                                                            capturedArgs.add(null);
                                                        }
                                                        capturedArgs.set(idx - 1, pArgs[1]);
                                                    }
                                                    return pMethod.invoke(ps, pArgs);
                                                });
                                    }
                                    return cRes;
                                });
                    }
                    return result;
                });

        var reader = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(capturing), ContentPolicyTestFixture.allowingReads());
        invocation.accept(reader);
        assertThat(capturedSql).hasSize(1);

        List<String> planLines = new ArrayList<>();
        try (Connection conn = rawDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("EXPLAIN (FORMAT TEXT) " + capturedSql.getFirst())) {
            for (int i = 0; i < capturedArgs.size(); i++) {
                ps.setObject(i + 1, capturedArgs.get(i));
            }
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    planLines.add(rs.getString(1));
                }
            }
        }
        return String.join("\n", planLines);
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "content-search-reader-it-" + id);
    }

    private void article(long id, String title, ArticleType type, String visibility, String publishedAt) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, content_rating, published_at
                ) VALUES (?, ?, ?, 'PUBLISHED', ?, ?, '', 'GENERAL', ?)
                """, id, AUTHOR_ID, type.name(), visibility, title, Timestamp.from(Instant.parse(publishedAt)));
        if (type == ArticleType.LITERATURE) {
            jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", id);
        } else if (type == ArticleType.MUSIC) {
            jdbc.update("INSERT INTO content.music_article (article_id) VALUES (?)", id);
        }
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", id);
    }

    private void tag(long id, String name, String normalizedName) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)", id, name, normalizedName);
    }

    private void attachTag(long articleId, long tagId, int position) {
        jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, ?)",
                articleId, tagId, position);
    }

    private long collection(long ownerId, String name, String visibility) {
        return jdbc.queryForObject("""
                INSERT INTO collection.user_collection (owner_id, name, visibility, is_default)
                VALUES (?, ?, ?, false) RETURNING id
                """, Long.class, ownerId, name, visibility);
    }

    private void collect(long collectionId, long articleId, String at) {
        jdbc.update("""
                INSERT INTO collection.collection_article (collection_id, article_id, added_by, created_at)
                VALUES (?, ?, ?, ?)
                """, collectionId, articleId, AUTHOR_ID, Timestamp.from(Instant.parse(at)));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?, ?, ?, ?, ?)",
                ARTICLE_TITLE_ONLY, ARTICLE_TAG_ONLY, ARTICLE_COMBINED,
                ARTICLE_WILDCARD, ARTICLE_PRIVATE, ARTICLE_UNLISTED);
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?, ?, ?)",
                TAG_SOLSTICE, TAG_COMBINED_PRIMARY, TAG_COMBINED_SECONDARY, TAG_WILDCARD);
        jdbc.update("DELETE FROM collection.user_collection WHERE owner_id IN (?, ?)", AUTHOR_ID, VISITOR_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, VISITOR_ID);
    }
}
