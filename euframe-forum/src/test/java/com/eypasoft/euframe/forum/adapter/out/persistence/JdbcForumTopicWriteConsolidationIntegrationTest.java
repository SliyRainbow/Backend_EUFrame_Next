package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort.PollOptionRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort.PollRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelInput;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.NewTopic;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcForumTopicWriteConsolidationIntegrationTest {
    private static final long AUTHOR = 9_993_601L;

    private JdbcTemplate jdbc;
    private JdbcForumTopicAdapter topics;
    private JdbcForumTagAdapter tags;
    private JdbcForumPollAdapter polls;
    private long boardId;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        topics = new JdbcForumTopicAdapter(named, new JsoupForumContentSanitizer());
        tags = new JdbcForumTagAdapter(named);
        polls = new JdbcForumPollAdapter(named);

        jdbc.update("INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at) "
                + "VALUES (?, 'forum-write-consolidation', 'x', 'USER', 1, now(), now())", AUTHOR);
        boardId = jdbc.queryForObject(
                "INSERT INTO forum.board(slug, name) VALUES ('write-consolidation-board', 'Write Consolidation') RETURNING id",
                Long.class);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM forum.poll_vote WHERE poll_id IN ("
                + "SELECT id FROM forum.poll WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?))", boardId);
        jdbc.update("DELETE FROM forum.poll_option WHERE poll_id IN ("
                + "SELECT id FROM forum.poll WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?))", boardId);
        jdbc.update("DELETE FROM forum.poll WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", boardId);
        jdbc.update("DELETE FROM forum.topic_view_dedup WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", boardId);
        jdbc.update("DELETE FROM forum.topic_tag WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", boardId);
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM forum.tag WHERE created_by = ?", AUTHOR);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", boardId);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR);
    }

    @Test
    void recordUniqueViewDeduplicatesPerViewerPerDayAndGuardsPublishedStatus() {
        long publishedId = insertTopic("PUBLISHED");
        long draftId = insertTopic("DRAFT");
        LocalDate day1 = LocalDate.of(2026, 6, 10);
        LocalDate day2 = day1.plusDays(1);

        assertThat(topics.recordUniqueView(publishedId, "u:100", day1)).isTrue();
        assertThat(topics.recordUniqueView(publishedId, "u:100", day1)).isFalse();
        assertThat(topics.recordUniqueView(publishedId, "u:200", day1)).isTrue();
        assertThat(topics.recordUniqueView(publishedId, "u:100", day2)).isTrue();
        assertThat(topics.findById(publishedId).orElseThrow().viewCount()).isEqualTo(3L);

        assertThat(topics.recordUniqueView(draftId, "u:100", day1)).isFalse();
        assertThat(topics.findById(draftId).orElseThrow().viewCount()).isZero();
    }

    @Test
    void upsertBatchCreatesReusesDeduplicatesAndSupportsTopicLabelEdits() {
        assertThat(tags.upsertBatch(List.of(), AUTHOR)).isEmpty();

        List<LabelInput> initial = List.of(
                new LabelInput("TOPIC", "cons-topic"),
                new LabelInput("TAG", "cons-tag-z"),
                new LabelInput("TAG", "cons-tag-a"),
                new LabelInput("TAG", "cons-tag-z")
        );
        List<Long> initialIds = tags.upsertBatch(initial, AUTHOR);
        assertThat(initialIds).hasSize(3).doesNotHaveDuplicates();
        assertThat(jdbc.queryForObject("SELECT name FROM forum.tag WHERE id = ?", String.class, initialIds.get(0)))
                .isEqualTo("cons-topic");
        assertThat(jdbc.queryForObject("SELECT name FROM forum.tag WHERE id = ?", String.class, initialIds.get(1)))
                .isEqualTo("cons-tag-z");
        assertThat(jdbc.queryForObject("SELECT name FROM forum.tag WHERE id = ?", String.class, initialIds.get(2)))
                .isEqualTo("cons-tag-a");

        long topicId = insertTopic("PUBLISHED");
        tags.bindToTopic(topicId, initialIds);
        List<LabelRecord> attached = tags.listByTopicIds(Set.of(topicId)).get(topicId);
        assertThat(attached).extracting(LabelRecord::kind, LabelRecord::name)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("TOPIC", "cons-topic"),
                        org.assertj.core.groups.Tuple.tuple("TAG", "cons-tag-a"),
                        org.assertj.core.groups.Tuple.tuple("TAG", "cons-tag-z")
                );

        List<LabelInput> edited = List.of(
                new LabelInput("TOPIC", "cons-topic"),
                new LabelInput("TAG", "cons-tag-new"),
                new LabelInput("TAG", "cons-tag-a")
        );
        List<Long> editedIds = tags.upsertBatch(edited, AUTHOR);
        assertThat(editedIds).hasSize(3);
        assertThat(editedIds.get(0)).isEqualTo(initialIds.get(0));
        assertThat(editedIds.get(2)).isEqualTo(initialIds.get(2));
        assertThat(editedIds.get(1)).isNotIn(initialIds);

        tags.unbindAllFromTopic(topicId);
        tags.bindToTopic(topicId, editedIds);
        assertThat(tags.listByTopicIds(Set.of(topicId)).get(topicId))
                .extracting(LabelRecord::name)
                .containsExactly("cons-topic", "cons-tag-a", "cons-tag-new");

        Long removedUsage = jdbc.queryForObject("SELECT usage_count FROM forum.tag WHERE id = ?", Long.class, initialIds.get(1));
        Long keptUsage = jdbc.queryForObject("SELECT usage_count FROM forum.tag WHERE id = ?", Long.class, initialIds.get(0));
        Long addedUsage = jdbc.queryForObject("SELECT usage_count FROM forum.tag WHERE id = ?", Long.class, editedIds.get(1));
        assertThat(removedUsage).isZero();
        assertThat(keptUsage).isEqualTo(1L);
        assertThat(addedUsage).isEqualTo(1L);
    }

    @Test
    void insertPollInsertsAllOptionsInExactSortOrder() {
        long topicId = insertTopic("PUBLISHED");
        Instant endAt = Instant.parse("2027-01-01T00:00:00Z");
        List<String> optionLabels = List.of("First Option", "Second Option", "Third Option", "Fourth Option");

        long pollId = polls.insertPoll(topicId, "MULTIPLE", endAt, optionLabels);
        assertThat(pollId).isPositive();

        PollRecord loaded = polls.findByTopicId(topicId).orElseThrow();
        assertThat(loaded.id()).isEqualTo(pollId);
        assertThat(loaded.kind()).isEqualTo("MULTIPLE");
        assertThat(loaded.endAt()).isEqualTo(endAt);
        assertThat(loaded.options()).extracting(PollOptionRecord::label)
                .containsExactlyElementsOf(optionLabels);
        assertThat(loaded.options()).extracting(PollOptionRecord::voteCount)
                .containsOnly(0L);

        List<Integer> sorts = jdbc.queryForList(
                "SELECT sort FROM forum.poll_option WHERE poll_id = ? ORDER BY sort, id",
                Integer.class, pollId);
        assertThat(sorts).containsExactly(0, 1, 2, 3);
    }

    private long insertTopic(String status) {
        return topics.insertTopic(new NewTopic(
                boardId, AUTHOR, "DISCUSSION", "Consolidation title", "<p>Body</p>", "", status, "PUBLIC"));
    }
}
