package com.eypasoft.euframe.user.theme.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.theme.application.port.out.ThemePersistencePort;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.theme.domain.UserTheme;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

/**
 * {@code theme.user_theme} 的存取。每人一行，整份设置是一个 jsonb 文档，读写都是整份——
 * 不按文档里的字段查询，所以不需要实体映射，几条 SQL 直说更清楚。
 *
 * <p>保存用 {@code ON CONFLICT} 一条语句完成「有则替换、无则新建」：同一个人第一次保存时两个请求并发，
 * 也只会落下一行，不会撞主键。</p>
 *
 * <p>读出来的设置再按领域规则校验一遍。规则收紧或格式升级之后，读不懂的旧行按「没有主题」处理并记日志，
 * 绝不让资料接口因为一份主题报错——主题坏了，整站回到默认的样子就是最安全的结果。</p>
 */
@Component
class JdbcThemeStorageAdapter implements ThemePersistencePort {

    private static final Logger log = LoggerFactory.getLogger(JdbcThemeStorageAdapter.class);

    private static final String FIND_SQL = """
            SELECT enabled, schema_version, settings::text AS settings, updated_at
            FROM theme.user_theme
            WHERE user_id = :userId
            """;

    private static final String UPSERT_SQL = """
            INSERT INTO theme.user_theme (user_id, enabled, schema_version, settings, created_at, updated_at)
            VALUES (:userId, :enabled, :schemaVersion, CAST(:settings AS jsonb), :savedAt, :savedAt)
            ON CONFLICT (user_id) DO UPDATE
            SET enabled = EXCLUDED.enabled,
                schema_version = EXCLUDED.schema_version,
                settings = EXCLUDED.settings,
                updated_at = EXCLUDED.updated_at
            """;

    private static final String DELETE_SQL = "DELETE FROM theme.user_theme WHERE user_id = :userId";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    JdbcThemeStorageAdapter(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<UserTheme> find(long userId) {
        return jdbc.query(FIND_SQL, Map.of("userId", userId), (rs, rowNum) -> new StoredTheme(
                        rs.getBoolean("enabled"),
                        rs.getInt("schema_version"),
                        rs.getString("settings"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .stream().findFirst().flatMap(row -> readable(userId, row));
    }

    @Override
    public UserTheme save(UserTheme theme) {
        jdbc.update(UPSERT_SQL, new MapSqlParameterSource()
                .addValue("userId", theme.userId())
                .addValue("enabled", theme.enabled())
                .addValue("schemaVersion", ThemeSettings.SCHEMA_VERSION)
                .addValue("settings", write(theme.settings()))
                .addValue("savedAt", OffsetDateTime.ofInstant(theme.updatedAt(), ZoneOffset.UTC)));
        return theme;
    }

    @Override
    public void delete(long userId) {
        jdbc.update(DELETE_SQL, Map.of("userId", userId));
    }

    private Optional<UserTheme> readable(long userId, StoredTheme row) {
        if (row.schemaVersion() != ThemeSettings.SCHEMA_VERSION) {
            log.warn("主题设置的格式版本不认得，按没有主题处理 userId={} schemaVersion={}", userId, row.schemaVersion());
            return Optional.empty();
        }
        try {
            ThemeSettings settings = json.readValue(row.settings(), ThemeSettings.class);
            return Optional.of(new UserTheme(userId, row.enabled(), settings, row.updatedAt()));
        } catch (JsonProcessingException | BusinessException unreadable) {
            log.warn("主题设置读不懂，按没有主题处理 userId={} exceptionType={}", userId, unreadable.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private String write(ThemeSettings settings) {
        try {
            return json.writeValueAsString(settings);
        } catch (JsonProcessingException unexpected) {
            // 设置是本模块的记录类型，只有字符串、数字、枚举与列表，序列化不该失败
            throw new IllegalStateException("theme settings are not serializable", unexpected);
        }
    }

    private record StoredTheme(boolean enabled, int schemaVersion, String settings, Instant updatedAt) {
    }
}
