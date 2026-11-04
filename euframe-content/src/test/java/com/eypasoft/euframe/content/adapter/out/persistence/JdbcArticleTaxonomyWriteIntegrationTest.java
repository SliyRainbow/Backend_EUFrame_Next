package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 文章↔子分类关联的写入与读回：创建时落 article_taxonomy、更新时整体替换、
 * {@link JdbcArticleTaxonomyReader} 带名读回。数据自管（itw- 前缀 + 独立 ID 段）。
 */
class JdbcArticleTaxonomyWriteIntegrationTest {
    private static final long USER_ID = 9_140_099L;
    private static final long ASSET_ID = 9_140_010L;
    private static final long DIM_ID = 9_140_200L;
    private static final long TERM_1 = 9_140_201L;
    private static final long TERM_2 = 9_140_202L;

    private JdbcTemplate jdbc;
    private JdbcCreateContentArticleAdapter creator;
    private JdbcUpdateContentArticleAdapter updater;
    private JdbcArticleTaxonomyReader taxonomyReader;
    private Long createdArticleId;

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
        creator = new JdbcCreateContentArticleAdapter(named);
        updater = new JdbcUpdateContentArticleAdapter(named);
        taxonomyReader = new JdbcArticleTaxonomyReader(named);
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void writesAssignmentsOnCreateAndReadsThemBackWithNames() {
        var created = creator.create(UUID.randomUUID(), USER_ID, "a".repeat(64),
                videoModel("itw-create", List.of(
                        new ContentArticleWriteModel.TaxonomyAssignment(DIM_ID, TERM_1, 0),
                        new ContentArticleWriteModel.TaxonomyAssignment(DIM_ID, TERM_2, 1)
                )));
        createdArticleId = created.articleId();

        Integer rows = jdbc.queryForObject(
                "SELECT count(*) FROM content.article_taxonomy WHERE article_id = ?", Integer.class, createdArticleId);
        assertThat(rows).isEqualTo(2);

        List<ArticleTaxonomyReader.Assignment> assignments = taxonomyReader.assignmentsOf(createdArticleId);
        assertThat(assignments).extracting(ArticleTaxonomyReader.Assignment::termId).containsExactly(TERM_1, TERM_2);
        assertThat(assignments).allSatisfy(a -> {
            assertThat(a.dimensionId()).isEqualTo(DIM_ID);
            assertThat(a.dimensionKey()).isEqualTo("itw-format");
            assertThat(a.termNameZh()).isNotBlank();
        });
    }

    @Test
    void replacesAssignmentsOnUpdate() {
        var created = creator.create(UUID.randomUUID(), USER_ID, "b".repeat(64),
                videoModel("itw-update", List.of(
                        new ContentArticleWriteModel.TaxonomyAssignment(DIM_ID, TERM_1, 0)
                )));
        createdArticleId = created.articleId();

        updater.update(createdArticleId, USER_ID, created.version(),
                videoModel("itw-update", List.of(
                        new ContentArticleWriteModel.TaxonomyAssignment(DIM_ID, TERM_2, 0)
                )));

        assertThat(taxonomyReader.assignmentsOf(createdArticleId))
                .extracting(ArticleTaxonomyReader.Assignment::termId)
                .containsExactly(TERM_2);
    }

    private ContentArticleWriteModel videoModel(String slug, List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy) {
        return new ContentArticleWriteModel(
                ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, slug,
                "Taxonomy write", "Summary", "<p>Body</p>", List.of(), null, ContentRating.GENERAL,
                Instant.parse("2026-07-19T00:00:00Z"), List.of(), taxonomy,
                new ContentArticleWriteModel.VideoWriteModel(List.of(
                        new ContentArticleWriteModel.VideoEpisodeWriteModel(
                                "Episode", 0, ASSET_ID, null, 1000L, false, List.of()
                        )
                ))
        );
    }

    private void seed() {
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, username, password, role, status, created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER_ID, "taxonomy-write-it-" + USER_ID);
        jdbc.update("""
                INSERT INTO content.media_asset
                    (id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                     media_kind, mime_type, byte_size, sha256, duration_ms, status)
                VALUES (?, ?, 's3', 'content', 'video/itw.mp4', 'itw.mp4', 'VIDEO', 'video/mp4', 100, ?, 1000, 'READY')
                """, ASSET_ID, USER_ID, "f".repeat(64));
        jdbc.update("""
                INSERT INTO content.taxonomy_dimension
                    (id, article_type, dimension_key, name_zh, name_en, selection_mode)
                VALUES (?, 'VIDEO', 'itw-format', '视频形式', 'Format', 'MULTI')
                """, DIM_ID);
        jdbc.update("""
                INSERT INTO content.taxonomy_term (id, dimension_id, term_key, name_zh, name_en)
                VALUES (?, ?, 'itw-a', '甲', 'A'), (?, ?, 'itw-b', '乙', 'B')
                """, TERM_1, DIM_ID, TERM_2, DIM_ID);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article_taxonomy WHERE dimension_id = ?", DIM_ID);
        jdbc.update("DELETE FROM content.taxonomy_term WHERE dimension_id = ?", DIM_ID);
        jdbc.update("DELETE FROM content.taxonomy_dimension WHERE id = ?", DIM_ID);
        jdbc.update("""
                DELETE FROM content.article_command
                WHERE article_id IN (SELECT id FROM content.article WHERE author_id = ?)
                """, USER_ID);
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", USER_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id = ?", ASSET_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
