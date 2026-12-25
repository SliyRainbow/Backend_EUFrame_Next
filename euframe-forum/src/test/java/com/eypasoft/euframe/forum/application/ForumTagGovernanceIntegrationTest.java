package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumModerationAuditAdapter;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumTagAdapter;
import com.eypasoft.euframe.forum.api.ManageForumTagsUseCase.TagListFilter;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForumTagGovernanceIntegrationTest {
    private static final long OPERATOR = 9_993_200L;
    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcForumTagAdapter tagAdapter;
    private ForumTagAdministrationService service;
    private long boardId;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        tagAdapter = new JdbcForumTagAdapter(named);
        var auditAdapter = new JdbcForumModerationAuditAdapter(named);
        service = new ForumTagAdministrationService(tagAdapter, auditAdapter);

        jdbc.update("INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at) "
                + "VALUES (?, 'forum-tag-admin', 'x', 'EDITOR', 1, now(), now())", OPERATOR);
        boardId = jdbc.queryForObject(
                "INSERT INTO forum.board(slug, name) VALUES ('tag-gov-board', 'Tag Gov Board') RETURNING id",
                Long.class);
        jdbc.update("DELETE FROM system.search_index_dirty WHERE scope = 'FORUM_TOPIC'");
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM forum.moderation_event WHERE operator_id = ?", OPERATOR);
        jdbc.update("DELETE FROM forum.topic_tag WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", boardId);
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM forum.tag WHERE created_by = ?", OPERATOR);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", boardId);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", OPERATOR);
        jdbc.update("DELETE FROM system.search_index_dirty WHERE scope = 'FORUM_TOPIC'");
    }

    @Test
    void createsPinsRenamesAndAuditsOfficialSubjectsWhileRejectingPinnedTags() {
        ForumAdministrationView.TagItem created = service.createTag("TOPIC", " ##冬季创作接力 ", true, OPERATOR);
        assertThat(created.name()).isEqualTo("冬季创作接力");
        assertThat(created.kind()).isEqualTo("TOPIC");
        assertThat(created.pinned()).isTrue();
        assertThat(created.usageCount()).isZero();

        assertThatThrownBy(() -> service.createTag("TOPIC", "冬季创作接力", false, OPERATOR))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(409);

        assertThatThrownBy(() -> service.createTag("TAG", "求助", true, OPERATOR))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(400);

        long topicId = insertPost("PUBLISHED");
        tagAdapter.bindToTopic(topicId, List.of(created.id()));
        jdbc.update("DELETE FROM system.search_index_dirty WHERE scope = 'FORUM_TOPIC' AND target_id = ?", topicId);

        ForumAdministrationView.TagItem renamed = service.renameTag(created.id(), "#冬日创作接力", OPERATOR);
        assertThat(renamed.name()).isEqualTo("冬日创作接力");
        assertThat(renamed.usageCount()).isEqualTo(1L);
        assertThat(renamed.publishedCount()).isEqualTo(1L);
        assertThat(isMarkedSearchDirty(topicId)).isTrue();

        ForumAdministrationView.TagItem unpinned = service.pinTag(created.id(), false, OPERATOR);
        assertThat(unpinned.pinned()).isFalse();

        List<String> actions = jdbc.queryForList(
                "SELECT action FROM forum.moderation_event WHERE target_type = 'TAG' AND operator_id = ? ORDER BY id",
                String.class, OPERATOR);
        assertThat(actions).containsExactly("CREATE", "RENAME", "UNPIN");
    }

    @Test
    void mergesDuplicateTagsWithoutDoubleCountingOverlappingTopicsAndQueuesSearchDirty() {
        long canonicalId = tagAdapter.upsert("TAG", "同人二创", OPERATOR);
        long duplicateId = tagAdapter.upsert("TAG", "二创交流", OPERATOR);
        long subjectId = tagAdapter.upsert("TOPIC", "同人二创", OPERATOR);

        long sharedPost = insertPost("PUBLISHED");
        long exclusivePost = insertPost("PENDING");
        tagAdapter.bindToTopic(sharedPost, List.of(canonicalId, duplicateId));
        tagAdapter.bindToTopic(exclusivePost, List.of(duplicateId));
        jdbc.update("DELETE FROM system.search_index_dirty WHERE scope = 'FORUM_TOPIC'");

        assertThatThrownBy(() -> service.mergeTag(duplicateId, subjectId, OPERATOR))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(400);

        assertThatThrownBy(() -> service.renameTag(duplicateId, "同人二创", OPERATOR))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(409);

        ForumAdministrationView.TagMergeResult merged = service.mergeTag(duplicateId, canonicalId, OPERATOR);
        assertThat(merged.affectedTopics()).isEqualTo(2);
        assertThat(merged.target().usageCount()).isEqualTo(2L);
        assertThat(merged.target().publishedCount()).isEqualTo(1L);
        assertThat(tagAdapter.findAdminById(duplicateId)).isEmpty();
        assertThat(isMarkedSearchDirty(sharedPost)).isTrue();
        assertThat(isMarkedSearchDirty(exclusivePost)).isTrue();
    }

    @Test
    void purgesOnlyUnpinnedZeroUsageEntriesAndDeletesBoundTagWithDirtyNotification() {
        ForumAdministrationView.TagItem pinnedEmpty = service.createTag("TOPIC", "官方预热话题", true, OPERATOR);
        long orphanSubject = tagAdapter.upsert("TOPIC", "废弃空话题", OPERATOR);
        long orphanTag = tagAdapter.upsert("TAG", "废弃空标签", OPERATOR);
        long draftBoundTag = tagAdapter.upsert("TAG", "草稿引用标签", OPERATOR);

        long draftPost = insertPost("DRAFT");
        tagAdapter.bindToTopic(draftPost, List.of(draftBoundTag));

        var unusedBefore = service.listTags(TagListFilter.UNUSED, null, 1, 20);
        assertThat(unusedBefore.content())
                .extracting(ForumAdministrationView.TagItem::id)
                .contains(orphanSubject, orphanTag)
                .doesNotContain(pinnedEmpty.id(), draftBoundTag);

        ForumAdministrationView.TagPurgeResult purgeResult = service.purgeUnusedTags(OPERATOR);
        assertThat(purgeResult.deletedCount()).isGreaterThanOrEqualTo(2);
        assertThat(tagAdapter.findAdminById(orphanSubject)).isEmpty();
        assertThat(tagAdapter.findAdminById(orphanTag)).isEmpty();
        assertThat(tagAdapter.findAdminById(pinnedEmpty.id())).isPresent();
        assertThat(tagAdapter.findAdminById(draftBoundTag)).isPresent();

        jdbc.update("DELETE FROM system.search_index_dirty WHERE scope = 'FORUM_TOPIC'");
        service.deleteTag(draftBoundTag, OPERATOR);
        assertThat(tagAdapter.findAdminById(draftBoundTag)).isEmpty();
        assertThat(isMarkedSearchDirty(draftPost)).isTrue();
    }

    private long insertPost(String status) {
        return jdbc.queryForObject("""
                INSERT INTO forum.topic
                (board_id, author_id, title, content_html, status, created_at, last_reply_at, published_at)
                VALUES (?, ?, 'Tag governance test post', '<p>Body</p>', ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                boardId,
                OPERATOR,
                status,
                Timestamp.from(NOW),
                Timestamp.from(NOW),
                "PUBLISHED".equals(status) ? Timestamp.from(NOW) : null);
    }

    private boolean isMarkedSearchDirty(long topicId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM system.search_index_dirty WHERE scope = 'FORUM_TOPIC' AND target_id = ?)",
                Boolean.class, topicId);
        return Boolean.TRUE.equals(exists);
    }
}
