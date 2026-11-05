package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V72 在已有数据上的效果：先迁到 V71 播种一条老站那样的深层回复链，再继续迁移。
 * <ul>
 *   <li>挂在楼中楼下面的回复（页面永远显示不出来）挂回所在的主评论，「回复 某某」不变；</li>
 *   <li>账号状态放开系统占位（2），被封禁的部分索引改成新口径，系统占位另有一个部分索引。</li>
 * </ul>
 */
class LegacyGuestCommentMigrationTest {
    private static final long AUTHOR = 9_850_001L;
    private static final long REPLIER = 9_850_002L;
    private static final long ARTICLE = 9_850_101L;

    @Test
    void reattachesDeepRepliesToTheirTopLevelCommentAndAllowsSystemAccounts() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("71").load().migrate();
            var jdbc = new JdbcTemplate(source);
            for (long user : new long[]{AUTHOR, REPLIER}) {
                jdbc.update("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                        VALUES (?, ?, 'x', 'USER', 1, now(), now(), 0, 0)
                        """, user, "v72-" + user);
            }
            jdbc.update("""
                    INSERT INTO content.article(id, author_id, article_type, status, visibility, title, body_html, published_at)
                    VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'V72', '', now())
                    """, ARTICLE, AUTHOR);
            long root = comment(jdbc, AUTHOR, null, null);
            long reply = comment(jdbc, REPLIER, root, AUTHOR);
            long deeper = comment(jdbc, AUTHOR, reply, REPLIER);
            long deepest = comment(jdbc, REPLIER, deeper, AUTHOR);

            Flyway.configure().dataSource(source).load().migrate();

            for (long moved : new long[]{reply, deeper, deepest}) {
                assertThat(jdbc.queryForObject("SELECT parent_id FROM interaction.comment WHERE id = ?", Long.class, moved))
                        .as("comment %d", moved).isEqualTo(root);
            }
            assertThat(jdbc.queryForObject("SELECT reply_to_user_id FROM interaction.comment WHERE id = ?", Long.class, deepest))
                    .isEqualTo(AUTHOR);

            jdbc.update("UPDATE identity.user_account SET status = 2 WHERE id = ?", REPLIER);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM pg_constraint
                    WHERE conrelid = 'identity.user_account'::regclass AND conname IN ('ck_user_account_status', 'ck_tb_user_status')
                    """, Long.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT indexdef FROM pg_indexes WHERE schemaname = 'identity' AND indexname = 'idx_user_account_banned'
                    """, String.class)).contains("WHERE (status <> ALL (ARRAY[1, 2]))");
            assertThat(jdbc.queryForObject("""
                    SELECT indexdef FROM pg_indexes WHERE schemaname = 'identity' AND indexname = 'idx_user_account_system'
                    """, String.class)).contains("WHERE (status = 2)");
        }
    }

    private static long comment(JdbcTemplate jdbc, long userId, Long parentId, Long replyToUserId) {
        return jdbc.queryForObject("""
                INSERT INTO interaction.comment(article_id, user_id, parent_id, reply_to_user_id, content_text)
                VALUES (?, ?, ?, ?, 'legacy') RETURNING id
                """, Long.class, ARTICLE, userId, parentId, replyToUserId);
    }
}
