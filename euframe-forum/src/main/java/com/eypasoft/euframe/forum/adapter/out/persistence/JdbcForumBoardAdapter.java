package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Repository
public class JdbcForumBoardAdapter implements ForumBoardPersistencePort {
    private static final String SELECT_COLUMNS = """
            SELECT b.id, b.slug, b.name, b.description, b.icon, b.category_id,
                   c.slug AS category_slug, c.name AS category_name,
                   b.view_access, b.post_access,
                   b.topic_count, b.reply_count, b.follow_count, b.last_active_at
            FROM forum.board b
            LEFT JOIN forum.board_category c ON c.id = b.category_id
            """;

    private static final RowMapper<BoardRecord> ROW_MAPPER = JdbcForumBoardAdapter::mapRow;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumBoardAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String ADMIN_SELECT = """
            SELECT b.id, b.slug, b.name, b.description, b.icon, b.sort, b.status, b.category_id,
                   c.slug AS category_slug, c.name AS category_name,
                   b.view_access, b.post_access,
                   b.topic_count, b.reply_count, b.follow_count, b.last_active_at
            FROM forum.board b
            LEFT JOIN forum.board_category c ON c.id = b.category_id
            """;

    private static final RowMapper<AdminBoardRecord> ADMIN_ROW_MAPPER = JdbcForumBoardAdapter::mapAdminRow;

    @Override
    public List<BoardRecord> listActive() {
        return jdbc.query(SELECT_COLUMNS + " WHERE b.status = 'ACTIVE' ORDER BY c.sort NULLS LAST, b.sort, b.id", ROW_MAPPER);
    }

    @Override
    public List<AdminBoardRecord> listAll() {
        return jdbc.query(ADMIN_SELECT + " ORDER BY c.sort NULLS LAST, b.sort, b.id", ADMIN_ROW_MAPPER);
    }

    @Override
    public Optional<BoardRecord> findActiveBySlug(String slug) {
        return jdbc.query(SELECT_COLUMNS + " WHERE b.status = 'ACTIVE' AND b.slug = :slug",
                        Map.of("slug", slug), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    public Optional<AdminBoardRecord> findAnyById(long boardId) {
        return jdbc.query(ADMIN_SELECT + " WHERE b.id = :id", Map.of("id", boardId), ADMIN_ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<Long> insertBoard(BoardUpsert command) {
        MapSqlParameterSource params = upsertParams(command).addValue("slug", command.slug());
        return jdbc.query("""
                        INSERT INTO forum.board (slug, name, description, icon, sort, status,
                                                 category_id, view_access, post_access)
                        VALUES (:slug, :name, :description, :icon, :sort, :status,
                                :categoryId, :viewAccess, :postAccess)
                        ON CONFLICT (slug) DO NOTHING
                        RETURNING id
                        """, params, (rs, i) -> rs.getLong(1))
                .stream().findFirst();
    }

    @Override
    @Transactional
    public boolean updateBoard(long boardId, BoardUpsert command) {
        return jdbc.update("""
                UPDATE forum.board
                SET name = :name, description = :description, icon = :icon,
                    sort = :sort, status = :status, category_id = :categoryId,
                    view_access = :viewAccess, post_access = :postAccess,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
                """, upsertParams(command).addValue("id", boardId)) > 0;
    }

    private static MapSqlParameterSource upsertParams(BoardUpsert command) {
        return new MapSqlParameterSource()
                .addValue("name", command.name())
                .addValue("description", command.description())
                .addValue("icon", command.icon())
                .addValue("sort", command.sort())
                .addValue("status", command.status())
                .addValue("categoryId", command.categoryId())
                .addValue("viewAccess", command.viewAccess())
                .addValue("postAccess", command.postAccess());
    }

    @Override
    public List<CategoryRecord> listCategories() {
        return jdbc.query("""
                SELECT c.id, c.slug, c.name, c.sort,
                       (SELECT count(*) FROM forum.board b WHERE b.category_id = c.id) AS board_count
                  FROM forum.board_category c
                 ORDER BY c.sort, c.id
                """, (rs, i) -> new CategoryRecord(
                rs.getLong("id"), rs.getString("slug"), rs.getString("name"),
                rs.getInt("sort"), rs.getLong("board_count")));
    }

    @Override
    public Optional<Long> insertCategory(String slug, String name, int sort) {
        return jdbc.query("""
                        INSERT INTO forum.board_category (slug, name, sort)
                        VALUES (:slug, :name, :sort)
                        ON CONFLICT (slug) DO NOTHING
                        RETURNING id
                        """, Map.of("slug", slug, "name", name, "sort", sort), (rs, i) -> rs.getLong(1))
                .stream().findFirst();
    }

    @Override
    public boolean updateCategory(long id, String name, int sort) {
        return jdbc.update("""
                UPDATE forum.board_category
                   SET name = :name, sort = :sort, updated_at = CURRENT_TIMESTAMP
                 WHERE id = :id
                """, Map.of("id", id, "name", name, "sort", sort)) > 0;
    }

    @Override
    public boolean deleteCategory(long id) {
        return jdbc.update("DELETE FROM forum.board_category WHERE id = :id", Map.of("id", id)) > 0;
    }

    @Override
    public Set<Long> findFollowedBoardIds(long userId, Collection<Long> boardIds) {
        if (boardIds == null || boardIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("""
                SELECT board_id FROM forum.board_follow
                WHERE user_id = :userId AND board_id IN (:boardIds)
                """, Map.of("userId", userId, "boardIds", boardIds), Long.class));
    }

    @Override
    public boolean isFollowing(long boardId, long userId) {
        Boolean following = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM forum.board_follow WHERE board_id = :boardId AND user_id = :userId
                )
                """, Map.of("boardId", boardId, "userId", userId), Boolean.class);
        return Boolean.TRUE.equals(following);
    }

    @Override
    @Transactional
    public Optional<FollowResult> addFollow(long boardId, long userId) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id FROM forum.board WHERE id = :boardId AND status = 'ACTIVE'
                        ), inserted AS (
                            INSERT INTO forum.board_follow (board_id, user_id)
                            SELECT id, :userId FROM target
                            ON CONFLICT (board_id, user_id) DO NOTHING
                            RETURNING 1
                        )
                        UPDATE forum.board b
                        SET follow_count = b.follow_count + (SELECT count(*) FROM inserted),
                            updated_at = CURRENT_TIMESTAMP
                        FROM target
                        WHERE b.id = target.id
                        RETURNING b.follow_count
                        """, Map.of("boardId", boardId, "userId", userId),
                        (rs, i) -> new FollowResult(true, rs.getLong(1)))
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<FollowResult> removeFollow(long boardId, long userId) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id FROM forum.board WHERE id = :boardId AND status = 'ACTIVE'
                        ), deleted AS (
                            DELETE FROM forum.board_follow f
                            USING target
                            WHERE f.board_id = target.id AND f.user_id = :userId
                            RETURNING 1
                        )
                        UPDATE forum.board b
                        SET follow_count = GREATEST(0, b.follow_count - (SELECT count(*) FROM deleted)),
                            updated_at = CURRENT_TIMESTAMP
                        FROM target
                        WHERE b.id = target.id
                        RETURNING b.follow_count
                        """, Map.of("boardId", boardId, "userId", userId),
                        (rs, i) -> new FollowResult(false, rs.getLong(1)))
                .stream().findFirst();
    }

    private static BoardRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp lastActiveAt = rs.getTimestamp("last_active_at");
        return new BoardRecord(
                rs.getLong("id"),
                rs.getString("slug"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("icon"),
                categoryId(rs),
                rs.getString("category_slug"),
                rs.getString("category_name"),
                rs.getString("view_access"),
                rs.getString("post_access"),
                rs.getLong("topic_count"),
                rs.getLong("reply_count"),
                rs.getLong("follow_count"),
                lastActiveAt == null ? null : lastActiveAt.toInstant()
        );
    }

    private static AdminBoardRecord mapAdminRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminBoardRecord(
                rs.getLong("id"),
                rs.getString("slug"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("icon"),
                rs.getInt("sort"),
                rs.getString("status"),
                categoryId(rs),
                rs.getString("category_slug"),
                rs.getString("category_name"),
                rs.getString("view_access"),
                rs.getString("post_access"),
                rs.getLong("topic_count"),
                rs.getLong("reply_count"),
                rs.getLong("follow_count"),
                instant(rs, "last_active_at")
        );
    }

    private static Long categoryId(ResultSet rs) throws SQLException {
        long value = rs.getLong("category_id");
        return rs.wasNull() ? null : value;
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
