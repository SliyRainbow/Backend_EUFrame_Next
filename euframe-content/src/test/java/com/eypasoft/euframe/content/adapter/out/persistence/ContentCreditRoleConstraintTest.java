package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证作品、曲目、歌词和字幕署名约束使用统一的角色词表，并保留历史回填所需取值。
 */
class ContentCreditRoleConstraintTest {

    private static final Set<String> SUPPORTED_ROLES = Set.of(
            "AUTHOR", "ILLUSTRATOR", "COMPOSER", "ARRANGER", "PERFORMER", "LYRICIST", "TRANSLATOR",
            "VOICE_ACTOR", "DEVELOPER", "PUBLISHER", "SUBTITLER", "OTHER");

    /** 约束定义里的角色名；排除 {@code ::character varying} 这类不带引号的类型标注。 */
    private static final Pattern QUOTED_ROLE = Pattern.compile("'([A-Z][A-Z_]*)'");

    private final JdbcTemplate jdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());

    @ParameterizedTest
    @ValueSource(strings = {"article_credit", "track_credit", "lyrics_credit", "subtitle_credit"})
    void creditTablesUseTheSupportedRoleVocabulary(String table) {
        Set<String> inDatabase = rolesAllowedBy(table);

        assertThat(inDatabase)
                .as("content.%s 的 role CHECK 应使用统一的署名角色词表", table)
                .containsExactlyInAnyOrderElementsOf(SUPPORTED_ROLES);
    }

    /** 回填用到的两个角色必须存在，否则 V49 的回填语句会在约束上失败。 */
    @Test
    void rolesUsedByTheV49BackfillExist() {
        assertThat(rolesAllowedBy("article_credit")).contains("OTHER", "DEVELOPER");
        assertThat(rolesAllowedBy("track_credit")).contains("OTHER");
    }

    private Set<String> rolesAllowedBy(String table) {
        List<String> definitions = jdbc.queryForList("""
                SELECT pg_get_constraintdef(c.oid)
                FROM pg_constraint c
                JOIN pg_class t ON t.oid = c.conrelid
                JOIN pg_namespace n ON n.oid = t.relnamespace
                WHERE n.nspname = 'content' AND t.relname = ? AND c.conname = ?
                """, String.class, table, "ck_" + table + "_role");

        assertThat(definitions).as("content.%s 应当有 ck_%s_role 约束", table, table).hasSize(1);

        Set<String> roles = new LinkedHashSet<>();
        Matcher matcher = QUOTED_ROLE.matcher(definitions.getFirst());
        while (matcher.find()) roles.add(matcher.group(1));
        return roles;
    }
}
