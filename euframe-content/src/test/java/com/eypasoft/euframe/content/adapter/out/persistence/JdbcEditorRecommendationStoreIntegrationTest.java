package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.EditorRecommendationService;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcEditorRecommendationStoreIntegrationTest {
    private static final long AUTHOR = 9_835_901L;
    private static final long EDITOR = 9_835_902L;
    private static final long ARTICLE = 9_835_903L;
    private JdbcTemplate jdbc;
    private EditorRecommendationService service;
    private JdbcContentFeedReader feed;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        service = new EditorRecommendationService(new JdbcEditorRecommendationStore(named));
        feed = new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        cleanup();
        for (long id : List.of(AUTHOR, EDITOR)) {
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,status,role,created_at,updated_at)
                    VALUES (?,?,'integration-test',1,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                    """, id, "editor-recommendation-" + id, id == EDITOR ? "EDITOR" : "USER");
        }
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,title,summary,body_html,published_at,created_at,updated_at)
                VALUES (?,?,'GAME','PUBLISHED','PUBLIC','Test game','Author summary','<p>Author body</p>',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, ARTICLE, AUTHOR);
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id=?", ARTICLE);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?)", AUTHOR, EDITOR);
    }

    @Test
    void persistsEditorialCopyWithoutReplacingTheAuthorSummaryAndProjectsItIntoTheFeed() {
        var initial = service.get(ARTICLE);
        assertThat(initial.text()).isEmpty();
        var saved = service.update(ARTICLE, "编辑推荐：值得体验的冒险", initial.version(), EDITOR);
        assertThat(service.get(ARTICLE)).isEqualTo(saved);
        assertThat(jdbc.queryForObject("SELECT summary FROM content.article WHERE id=?", String.class, ARTICLE)).isEqualTo("Author summary");
        assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id=?", String.class, ARTICLE)).isEqualTo("<p>Author body</p>");
        assertThat(jdbc.queryForObject("SELECT editor_recommendation_by FROM content.article WHERE id=?", Long.class, ARTICLE)).isEqualTo(EDITOR);
        var rows = feed.readByIds(List.of(ARTICLE), ContentRating.GENERAL);
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().editorRecommendation()).isEqualTo(saved.text());
        assertThat(rows.getFirst().summary()).isEqualTo("Author summary");
        assertThatThrownBy(() -> service.update(ARTICLE, "stale", initial.version(), EDITOR)).isInstanceOf(BusinessException.class);
        var cleared = service.update(ARTICLE, "   ", saved.version(), EDITOR);
        assertThat(cleared.text()).isEmpty();
        assertThat(feed.readByIds(List.of(ARTICLE), ContentRating.GENERAL).getFirst().editorRecommendation()).isNull();
    }

    @Test
    void editorialCopyDoesNotBypassVisibilityOrAllowEditingDeletedWorks() {
        var initial = service.get(ARTICLE);
        service.update(ARTICLE, "private recommendation", initial.version(), EDITOR);
        jdbc.update("UPDATE content.article SET visibility='PRIVATE' WHERE id=?", ARTICLE);
        assertThat(feed.readByIds(List.of(ARTICLE), ContentRating.GENERAL)).isEmpty();
        jdbc.update("UPDATE content.article SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", ARTICLE);
        assertThatThrownBy(() -> service.get(ARTICLE)).isInstanceOf(BusinessException.class);
    }
}
