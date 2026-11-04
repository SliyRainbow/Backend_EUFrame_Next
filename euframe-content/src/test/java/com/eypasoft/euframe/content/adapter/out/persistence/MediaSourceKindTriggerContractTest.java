package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 媒体引用派生表 {@code content.article_media} 由数据库触发器维护，不由 Java 代码维护。
 *
 * <p>这条规则的代价是它在 Java 侧完全不可见：新增一种作品类型时，只加了
 * {@link MediaSourceKind} 而忘记加触发器，媒体索引会静默缺失，任何单元测试都发现不了。
 * 这里把「每个来源类型都必须有对应的同步触发器」变成会失败的契约。</p>
 *
 * <p>命名约定：{@code MediaSourceKind.FOO_BAR} 对应触发器 {@code trg_sync_media_foo_bar}。
 * 新增来源类型时按此约定加迁移，不要改这条测试来迁就实现。</p>
 */
class MediaSourceKindTriggerContractTest {

    private static final String TRIGGER_PREFIX = "trg_sync_media_";

    private final JdbcTemplate jdbc = new JdbcTemplate(PostgresIntegrationDatabase.dataSource());

    @Test
    void everyMediaSourceKindHasASynchronizingTrigger() {
        List<String> existing = jdbc.queryForList("""
                SELECT t.tgname
                FROM pg_trigger t
                JOIN pg_class c ON c.oid = t.tgrelid
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'content' AND NOT t.tgisinternal
                """, String.class);

        List<String> expected = Arrays.stream(MediaSourceKind.values())
                .map(kind -> TRIGGER_PREFIX + kind.name().toLowerCase(Locale.ROOT))
                .toList();

        assertThat(existing)
                .as("每个 MediaSourceKind 都要有 %s<小写枚举名> 触发器维护 content.article_media；"
                        + "新增作品类型时请一并加迁移", TRIGGER_PREFIX)
                .containsAll(expected);
    }

    @Test
    void noOrphanSynchronizingTriggerWithoutAMediaSourceKind() {
        List<String> syncTriggers = jdbc.queryForList("""
                SELECT t.tgname
                FROM pg_trigger t
                JOIN pg_class c ON c.oid = t.tgrelid
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'content' AND NOT t.tgisinternal AND t.tgname LIKE ?
                """, String.class, TRIGGER_PREFIX + "%");

        List<String> known = Arrays.stream(MediaSourceKind.values())
                .map(kind -> TRIGGER_PREFIX + kind.name().toLowerCase(Locale.ROOT))
                .toList();

        // 反向也要成立：留下没有对应枚举的触发器，说明注册表与数据库已经漂移
        assertThat(syncTriggers).as("同步触发器与 MediaSourceKind 必须一一对应").isSubsetOf(known);
    }
}
