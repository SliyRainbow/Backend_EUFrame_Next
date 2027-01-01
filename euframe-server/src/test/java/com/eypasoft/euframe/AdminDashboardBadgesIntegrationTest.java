package com.eypasoft.euframe;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminDashboardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 端到端验证管理端待办角标聚合的 SQL 查询次数与准确性：
 * 管理员路径不超过 10 条计数 SQL，非管理员编辑路径不超过 4 条计数 SQL，
 * 且版主待审申请计数突破原 200 条列表上限。
 */
@Import(AdminDashboardBadgesIntegrationTest.SqlCountingConfig.class)
class AdminDashboardBadgesIntegrationTest extends ApplicationHttpTestSupport {

    @Autowired
    private AdminDashboardService dashboardService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SqlQueryRecorder sqlRecorder;

    @Test
    void adminAndEditorBadgeFetchesExecuteBoundedCountOnlyQueriesAndUncappedModeratorCount() {
        long userId = 915001L;
        long boardId = 915011L;

        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at)
                VALUES (?, 'badge-probe-user', 'fixture', 'USER', 1, now(), now())
                ON CONFLICT (id) DO NOTHING
                """, userId);
        jdbc.update("""
                INSERT INTO forum.board(id, slug, name)
                VALUES (?, 'badge-probe-board', 'Badge Probe Board')
                ON CONFLICT (id) DO NOTHING
                """, boardId);

        // 1 pending article
        jdbc.update("""
                INSERT INTO content.article(id, author_id, article_type, title, summary, body_html, status, visibility, content_rating)
                VALUES (915101, ?, 'LITERATURE', 'Pending Work', 'sum', '<p>body</p>', 'IN_REVIEW', 'PUBLIC', 'GENERAL')
                """, userId);
        // 1 pending topic
        jdbc.update("""
                INSERT INTO forum.topic(id, board_id, author_id, title, content_html, status)
                VALUES (915201, ?, ?, 'Pending Topic', '<p>topic</p>', 'PENDING')
                """, boardId, userId);
        // 1 pending comment
        jdbc.update("""
                INSERT INTO interaction.comment(id, article_id, user_id, content_text, status)
                VALUES (915301, 915101, ?, 'Pending comment', 'PENDING')
                """, userId);
        // 1 open report
        jdbc.update("""
                INSERT INTO moderation.report(id, target_type, target_id, reporter_id, reason, detail, status)
                VALUES (915401, 'ARTICLE', 915101, ?, 'SPAM', 'detail', 'OPEN')
                """, userId);
        // 205 pending moderator applications (exceeds previous 200-row cap)
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at)
                SELECT 916000 + g, 'badge-mod-user-' || g, 'fixture', 'USER', 1, now(), now()
                FROM generate_series(1, 205) AS g
                ON CONFLICT (id) DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO forum.moderator_application(board_id, user_id, reason, status)
                SELECT ?, 916000 + g, 'apply', 'PENDING'
                FROM generate_series(1, 205) AS g
                """, boardId);

        // Warm up JPA / JDBC metadata once before measuring query count
        dashboardService.getBadges(true);

        sqlRecorder.start();
        AdminDTO.DashboardBadges adminBadges = dashboardService.getBadges(true);
        List<String> adminQueries = sqlRecorder.stopAndSnapshot();

        assertThat(adminBadges.getContent()).isGreaterThanOrEqualTo(1L);
        assertThat(adminBadges.getForumTopics()).isGreaterThanOrEqualTo(1L);
        assertThat(adminBadges.getComments()).isGreaterThanOrEqualTo(1L);
        assertThat(adminBadges.getOpenReports()).isGreaterThanOrEqualTo(1L);
        assertThat(adminBadges.getModeratorApplications()).isGreaterThanOrEqualTo(205L);
        assertThat(adminQueries)
                .as("Admin badge fetch should execute at most 10 SQL count queries, got: %s", adminQueries)
                .hasSizeLessThanOrEqualTo(10);

        sqlRecorder.start();
        AdminDTO.DashboardBadges editorBadges = dashboardService.getBadges(false);
        List<String> editorQueries = sqlRecorder.stopAndSnapshot();

        assertThat(editorBadges.getContent()).isEqualTo(adminBadges.getContent());
        assertThat(editorBadges.getForumTopics()).isEqualTo(adminBadges.getForumTopics());
        assertThat(editorBadges.getComments()).isEqualTo(adminBadges.getComments());
        assertThat(editorBadges.getOpenReports()).isEqualTo(adminBadges.getOpenReports());
        assertThat(editorBadges.getModeratorApplications()).isZero();
        assertThat(editorBadges.getMerchantApplications()).isZero();
        assertThat(editorBadges.getProducts()).isZero();
        assertThat(editorBadges.getAfterSales()).isZero();
        assertThat(editorBadges.getRefunds()).isZero();
        assertThat(editorBadges.getWithdrawals()).isZero();
        assertThat(editorQueries)
                .as("Editor badge fetch should execute at most 4 SQL count queries, got: %s", editorQueries)
                .hasSizeLessThanOrEqualTo(4);
    }

    static final class SqlQueryRecorder {
        private final AtomicBoolean active = new AtomicBoolean(false);
        private final CopyOnWriteArrayList<String> queries = new CopyOnWriteArrayList<>();
        private volatile Thread ownerThread;

        void start() {
            queries.clear();
            ownerThread = Thread.currentThread();
            active.set(true);
        }

        List<String> stopAndSnapshot() {
            active.set(false);
            ownerThread = null;
            return List.copyOf(queries);
        }

        void record(String sql) {
            if (!active.get() || sql == null || sql.isBlank()) {
                return;
            }
            Thread current = Thread.currentThread();
            if (current == ownerThread || current.getName().startsWith("admin-badge-")) {
                queries.add(sql.replaceAll("\\s+", " ").trim());
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SqlCountingConfig {

        @Bean
        SqlQueryRecorder sqlQueryRecorder() {
            return new SqlQueryRecorder();
        }

        @Bean
        BeanPostProcessor countingDataSourcePostProcessor(SqlQueryRecorder recorder) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof DataSource dataSource) {
                        return wrapDataSource(dataSource, recorder);
                    }
                    return bean;
                }
            };
        }

        private static DataSource wrapDataSource(DataSource delegate, SqlQueryRecorder recorder) {
            return (DataSource) Proxy.newProxyInstance(
                    DataSource.class.getClassLoader(),
                    new Class<?>[]{DataSource.class},
                    (proxy, method, args) -> {
                        Object result = invoke(delegate, method, args);
                        if ("getConnection".equals(method.getName()) && result instanceof Connection connection) {
                            return wrapConnection(connection, recorder);
                        }
                        return result;
                    }
            );
        }

        private static Connection wrapConnection(Connection delegate, SqlQueryRecorder recorder) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        Object result = invoke(delegate, method, args);
                        if ("prepareStatement".equals(method.getName())
                                && result instanceof PreparedStatement ps
                                && args != null && args.length > 0 && args[0] instanceof String sql) {
                            return wrapPreparedStatement(ps, sql, recorder);
                        }
                        if ("createStatement".equals(method.getName()) && result instanceof Statement stmt) {
                            return wrapStatement(stmt, recorder);
                        }
                        return result;
                    }
            );
        }

        private static PreparedStatement wrapPreparedStatement(PreparedStatement delegate, String sql,
                                                               SqlQueryRecorder recorder) {
            return (PreparedStatement) Proxy.newProxyInstance(
                    PreparedStatement.class.getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if ("executeQuery".equals(name) || "execute".equals(name) || "executeUpdate".equals(name)) {
                            recorder.record(sql);
                        }
                        return invoke(delegate, method, args);
                    }
            );
        }

        private static Statement wrapStatement(Statement delegate, SqlQueryRecorder recorder) {
            return (Statement) Proxy.newProxyInstance(
                    Statement.class.getClassLoader(),
                    new Class<?>[]{Statement.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (("executeQuery".equals(name) || "execute".equals(name) || "executeUpdate".equals(name))
                                && args != null && args.length > 0 && args[0] instanceof String sql) {
                            recorder.record(sql);
                        }
                        return invoke(delegate, method, args);
                    }
            );
        }

        private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException ex) {
                throw ex.getTargetException();
            }
        }
    }
}
