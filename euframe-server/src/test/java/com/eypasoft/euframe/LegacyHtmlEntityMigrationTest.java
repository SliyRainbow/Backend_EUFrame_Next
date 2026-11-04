package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import db.migration.V68__decode_legacy_html_entities;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * V68 在当前表结构上跑一遍（整个过程在一个事务里，结束时回滚）：标题与标签名各解一层转义、
 * 不间断空格与连续空白收拢、search_text 跟着重算；没有转义的、解码后撞名的不动。
 */
class LegacyHtmlEntityMigrationTest {
    private static final long AUTHOR = 9_795_001L;

    @Test
    void decodesTitlesAndTagNamesOnceAndRebuildsTheSearchProjection() throws Exception {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection()) {
            connection.setAutoCommit(false);
            try {
                JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("""
                        INSERT INTO identity.user_account (id, username, password, role, status,
                                                           created_at, updated_at, version, token_version)
                        VALUES (?, 'entity-migration', 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                        """, AUTHOR);
                article(jdbc, 9_795_101L, "Win&amp;Mac", "<p>正文 &amp; 更多</p>");
                article(jdbc, 9_795_102L, "第三十六章&nbsp; 黑暗降临", "");
                article(jdbc, 9_795_103L, "&amp;lt;b&amp;gt; 只解一层", "");
                article(jdbc, 9_795_104L, "AT&T 与 R&D", "");
                tag(jdbc, 9_795_201L, "It&#39;s");
                tag(jdbc, 9_795_202L, "R&amp;D");
                tag(jdbc, 9_795_203L, "r&d");

                Context context = mock(Context.class);
                when(context.getConnection()).thenReturn(connection);
                new V68__decode_legacy_html_entities().migrate(context);

                assertThat(title(jdbc, 9_795_101L)).isEqualTo("Win&Mac");
                assertThat(jdbc.queryForObject("SELECT search_text FROM content.article WHERE id = ?", String.class, 9_795_101L))
                        .isEqualTo("Win&Mac\n摘要\n正文 & 更多");
                assertThat(title(jdbc, 9_795_102L)).isEqualTo("第三十六章 黑暗降临");
                assertThat(title(jdbc, 9_795_103L)).isEqualTo("&lt;b&gt; 只解一层");
                // 没有实体（& 后面不是「名字;」）：一个字都不动，投影也不重算
                assertThat(title(jdbc, 9_795_104L)).isEqualTo("AT&T 与 R&D");
                assertThat(jdbc.queryForObject("SELECT search_text FROM content.article WHERE id = ?", String.class, 9_795_104L))
                        .isEqualTo("旧投影");

                assertThat(jdbc.queryForObject("SELECT name || '|' || normalized_name FROM content.tag WHERE id = ?",
                        String.class, 9_795_201L)).isEqualTo("It's|it's");
                // 解码后与已有的「r&d」撞名：留给后台的同义词合并处理
                assertThat(jdbc.queryForObject("SELECT name FROM content.tag WHERE id = ?", String.class, 9_795_202L))
                        .isEqualTo("R&amp;D");
            } finally {
                connection.rollback();
            }
        }
    }

    private static void article(JdbcTemplate jdbc, long id, String title, String bodyHtml) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, summary, body_html,
                                             search_text, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', ?, '摘要', ?, '旧投影', CURRENT_TIMESTAMP)
                """, id, AUTHOR, title, bodyHtml);
    }

    private static void tag(JdbcTemplate jdbc, long id, String name) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)", id, name, name.toLowerCase(Locale.ROOT));
    }

    private static String title(JdbcTemplate jdbc, long id) {
        return jdbc.queryForObject("SELECT title FROM content.article WHERE id = ?", String.class, id);
    }
}
