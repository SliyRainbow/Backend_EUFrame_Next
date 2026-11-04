package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.domain.model.CreditRole;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 署名角色词表在 Java 与数据库两处各存了一份：{@link CreditRole} 枚举，以及
 * {@code content.article_credit} / {@code content.track_credit} 的 role CHECK 约束。
 *
 * <p>两份定义只要漂移，症状都很难查：枚举多了一个值，写入时被数据库拒绝，表现为运行期
 * {@code DataIntegrityViolationException}；数据库多了一个值，读出来的行在 Java 侧
 * {@code valueOf} 抛异常。两种都不会被普通单测发现。</p>
 *
 * <p>这里把「两份定义必须一一对应」变成会失败的契约，并且是<b>双向</b>的——只查一个方向的话，
 * 数据库里留下的废弃取值会一直没人发现。</p>
 */
class CreditRoleContractTest {

    /** 约束定义里的角色名；排除 {@code ::character varying} 这类不带引号的类型标注。 */
    private static final Pattern QUOTED_ROLE = Pattern.compile("'([A-Z][A-Z_]*)'");

    private final JdbcTemplate jdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());

    @ParameterizedTest
    @ValueSource(strings = {"article_credit", "track_credit", "lyrics_credit", "subtitle_credit"})
    void databaseAndEnumAgreeOnTheRoleVocabulary(String table) {
        Set<String> inDatabase = rolesAllowedBy(table);
        Set<String> inEnum = Arrays.stream(CreditRole.values())
                .map(Enum::name)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));

        assertThat(inDatabase)
                .as("content.%s 的 role CHECK 必须与 CreditRole 枚举完全一致；"
                        + "新增角色要同时改枚举和迁移", table)
                .containsExactlyInAnyOrderElementsOf(inEnum);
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
