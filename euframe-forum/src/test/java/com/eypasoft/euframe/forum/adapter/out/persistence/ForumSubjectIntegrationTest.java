package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase.Subject;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamCursor;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamFilter;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamSort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ForumSubjectIntegrationTest {
    private static final long AUTHOR = 9_993_100;
    private static final long BANNED = 9_993_101;
    private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcForumSubjectReader subjects;
    private JdbcForumTagAdapter labels;
    private JdbcForumTopicAdapter posts;
    private long board;
    private long subject;
    private long other;
    private long tag;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        subjects = new JdbcForumSubjectReader(named);
        labels = new JdbcForumTagAdapter(named);
        posts = new JdbcForumTopicAdapter(named, new JsoupForumContentSanitizer());
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at) "
                + "VALUES (?,'subject-author','x','USER',1,now(),now()),(?,'subject-banned','x','USER',0,now(),now())", AUTHOR, BANNED);
        board = jdbc.queryForObject("INSERT INTO forum.board(slug,name) VALUES ('subject-probe','Subject board') RETURNING id", Long.class);
        subject = labels.upsert("TOPIC", "subject-probe", AUTHOR);
        other = labels.upsert("TOPIC", "subject-other", AUTHOR);
        tag = labels.upsert("TAG", "subject-probe", AUTHOR);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM forum.topic_tag WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id=?)", board);
        jdbc.update("DELETE FROM forum.topic WHERE board_id=?", board);
        jdbc.update("DELETE FROM forum.tag WHERE created_by=?", AUTHOR);
        jdbc.update("DELETE FROM forum.board WHERE id=?", board);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?)", AUTHOR, BANNED);
    }

    @Test
    void discoveryAndCountsIgnoreDraftsHiddenPostsBannedAuthorsAndOrdinaryTags() {
        post(subject, "PUBLISHED", AUTHOR, "NONE");
        post(subject, "PUBLISHED", AUTHOR, "NONE");
        post(subject, "DRAFT", AUTHOR, "NONE");
        post(subject, "PENDING", AUTHOR, "NONE");
        post(subject, "REJECTED", AUTHOR, "NONE");
        post(subject, "DELETED", AUTHOR, "NONE");
        post(subject, "PUBLISHED", BANNED, "NONE");
        post(other, "DRAFT", AUTHOR, "NONE");
        post(tag, "PUBLISHED", AUTHOR, "NONE");
        assertThat(subjects.refreshSubjectDiscoverySummary()).isEqualTo(3);
        assertThat(subjects.refreshSubjectDiscoverySummary()).isZero();
        var result = subjects.discover("subject-", 8, null, false);
        assertThat(result).containsExactly(new Subject(Long.toString(subject), "subject-probe", 2));
        assertThat(subjects.find(other, null, false)).isEmpty();
        assertThat(subjects.find(tag, null, false)).isEmpty();
        assertThat(subjects.find(subject, null, false).orElseThrow().postCount()).isEqualTo(2);
        assertThat(subjects.discover("%", 8, null, false)).isEmpty();
        assertThat(subjects.discover("_", 8, null, false)).isEmpty();
    }

    @Test
    void boardVisibilityAppliesEquallyToSuggestionsMetadataAndAggregatedPosts() {
        post(subject, "PUBLISHED", AUTHOR, "NONE");
        jdbc.update("UPDATE forum.board SET view_access='SIGNIN' WHERE id=?", board);
        subjects.refreshSubjectDiscoverySummary();
        assertThat(subjects.discover("subject-probe", 8, null, false)).isEmpty();
        assertThat(subjects.discover("subject-probe", 8, AUTHOR, false))
                .containsExactly(new Subject(Long.toString(subject), "subject-probe", 1));
        assertThat(subjects.discover("subject-probe", 8, AUTHOR, true))
                .containsExactly(new Subject(Long.toString(subject), "subject-probe", 1));
        assertThat(subjects.find(subject, null, false)).isEmpty();
        assertThat(posts.listStream(null, StreamSort.NEWEST, StreamFilter.ALL, null, false, null, 20, subject)).isEmpty();
        assertThat(subjects.find(subject, AUTHOR, false)).isPresent();

        jdbc.update("UPDATE forum.board SET view_access='VIP' WHERE id=?", board);
        subjects.refreshSubjectDiscoverySummary();
        assertThat(subjects.discover("subject-probe", 8, null, false)).isEmpty();
        assertThat(subjects.discover("subject-probe", 8, AUTHOR, false)).isEmpty();
        assertThat(subjects.discover("subject-probe", 8, AUTHOR, true))
                .containsExactly(new Subject(Long.toString(subject), "subject-probe", 1));
        // Synthetic caller (viewerId == null && viewerVip == true) falls back to live visibility query.
        assertThat(subjects.discover("subject-probe", 8, null, true))
                .containsExactly(new Subject(Long.toString(subject), "subject-probe", 1));
        assertThat(subjects.find(subject, AUTHOR, false)).isEmpty();
        assertThat(subjects.find(subject, AUTHOR, true)).isPresent();

        jdbc.update("UPDATE forum.board SET status='HIDDEN' WHERE id=?", board);
        subjects.refreshSubjectDiscoverySummary();
        assertThat(subjects.discover("subject-probe", 8, AUTHOR, true)).isEmpty();
        assertThat(subjects.find(subject, AUTHOR, true)).isEmpty();
        assertThat(posts.listStream(null, StreamSort.NEWEST, StreamFilter.ALL, AUTHOR, true, null, 20, subject)).isEmpty();
    }

    @Test
    void subjectFilteringKeepsPinnedPostsAndCursorPagesScopedWithoutDuplicates() {
        long first = post(subject, "PUBLISHED", AUTHOR, "NONE");
        long second = post(subject, "PUBLISHED", AUTHOR, "NONE");
        long pinned = post(subject, "PUBLISHED", AUTHOR, "GLOBAL");
        post(other, "PUBLISHED", AUTHOR, "GLOBAL");
        post(other, "PUBLISHED", AUTHOR, "NONE");
        var page = posts.listStream(null, StreamSort.NEWEST, StreamFilter.ALL, null, false, null, 1, subject);
        assertThat(page).extracting(row -> row.id()).containsExactly(pinned);
        var cursor = StreamCursor.byTime(page.getFirst().createdAt(), page.getFirst().id());
        assertThat(posts.listStream(null, StreamSort.NEWEST, StreamFilter.ALL, null, false, cursor, 2, subject))
                .extracting(row -> row.id()).containsExactly(second, first);
        assertThat(posts.listStream(null, StreamSort.NEWEST, StreamFilter.ALL, null, false, null, 10, tag)).isEmpty();
        jdbc.update("UPDATE forum.topic SET featured=true WHERE id=?", first);
        assertThat(posts.listStream(board, StreamSort.NEWEST, StreamFilter.FEATURED, null, false, null, 20, subject))
                .extracting(row -> row.id()).containsExactly(first);
        jdbc.update("UPDATE forum.topic SET status='REJECTED' WHERE id=?", first);
        assertThat(subjects.find(subject, null, false).orElseThrow().postCount()).isEqualTo(2);
    }

    @Test
    void selectingTheSameNameReusesTheAssociationAndPublicationMakesItDiscoverable() {
        assertThat(labels.upsert("TOPIC", "subject-probe", AUTHOR)).isEqualTo(subject);
        long draft = post(subject, "DRAFT", AUTHOR, "NONE");
        labels.bindToTopic(draft, List.of(subject));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM forum.topic_tag WHERE topic_id=?", Long.class, draft)).isEqualTo(1);
        assertThat(subjects.find(subject, AUTHOR, false)).isEmpty();
        jdbc.update("UPDATE forum.topic SET status='PUBLISHED',published_at=now() WHERE id=?", draft);
        assertThat(subjects.find(subject, null, false)).isPresent();
        labels.unbindAllFromTopic(draft);
        labels.bindToTopic(draft, List.of(other));
        assertThat(subjects.find(subject, null, false)).isEmpty();
        assertThat(subjects.find(other, null, false).orElseThrow().postCount()).isEqualTo(1);
    }

    @Test
    void pinnedOfficialSubjectsSurfaceAtZeroPostsAndRankAheadOfOrganicSubjects() {
        post(subject, "PUBLISHED", AUTHOR, "NONE");
        post(subject, "PUBLISHED", AUTHOR, "NONE");
        subjects.refreshSubjectDiscoverySummary();
        long officialZeroPost = labels.insertStrict("TOPIC", "subject-official-event", true, AUTHOR).orElseThrow();
        long unpinnedZeroPost = labels.insertStrict("TOPIC", "subject-empty-organic", false, AUTHOR).orElseThrow();

        var discovered = subjects.discover("subject-", 8, null, false);
        assertThat(discovered).containsExactly(
                new Subject(Long.toString(officialZeroPost), "subject-official-event", 0, true),
                new Subject(Long.toString(subject), "subject-probe", 2, false)
        );
        // Exact match ranks ahead of pinned and higher-hot-score subjects.
        assertThat(subjects.discover("subject-probe", 8, null, false))
                .containsExactly(new Subject(Long.toString(subject), "subject-probe", 2, false));
        long broaderMatch = labels.insertStrict("TOPIC", "subject-probe-extra", true, AUTHOR).orElseThrow();
        assertThat(subjects.discover("subject-probe", 8, null, false)).containsExactly(
                new Subject(Long.toString(subject), "subject-probe", 2, false),
                new Subject(Long.toString(broaderMatch), "subject-probe-extra", 0, true)
        );
        labels.updatePinned(broaderMatch, false);

        assertThat(subjects.find(officialZeroPost, null, false))
                .contains(new Subject(Long.toString(officialZeroPost), "subject-official-event", 0, true));
        assertThat(subjects.find(unpinnedZeroPost, null, false)).isEmpty();

        labels.updatePinned(officialZeroPost, false);
        assertThat(subjects.find(officialZeroPost, null, false)).isEmpty();
        assertThat(subjects.discover("subject-", 8, null, false))
                .containsExactly(new Subject(Long.toString(subject), "subject-probe", 2, false));
    }

    private long post(long subjectId, String status, long author, String pinned) {
        long id = jdbc.queryForObject("INSERT INTO forum.topic "
                + "(board_id,author_id,title,content_html,status,pinned_scope,created_at,last_reply_at,published_at) "
                + "VALUES (?,?,'Subject post','<p>Body</p>',?,?,?,?,?) RETURNING id", Long.class,
                board, author, status, pinned, Timestamp.from(NOW), Timestamp.from(NOW), "PUBLISHED".equals(status) ? Timestamp.from(NOW) : null);
        labels.bindToTopic(id, List.of(subjectId));
        return id;
    }
}
