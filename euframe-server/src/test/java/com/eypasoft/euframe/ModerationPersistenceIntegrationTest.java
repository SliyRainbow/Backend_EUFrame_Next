package com.eypasoft.euframe;

import com.eypasoft.euframe.moderation.adapter.out.persistence.JdbcReportAdapter;
import com.eypasoft.euframe.moderation.adapter.out.persistence.JdbcUserSanctionAdapter;
import com.eypasoft.euframe.moderation.application.UserSanctionService;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ModerationPersistenceIntegrationTest {
    @Test
    void duplicateReportDoesNotAbortTheSurroundingTransaction() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var reports = new JdbcReportAdapter(new NamedParameterJdbcTemplate(source));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                VALUES(99992,'report-dedup-reporter','x','USER',1,now(),now())
                """);
        try {
            transaction.executeWithoutResult(status -> {
                assertThat(reports.insert("TOPIC", 99991, 99992, "SPAM", "")).isTrue();
                assertThat(reports.insert("TOPIC", 99991, 99992, "SPAM", "")).isFalse();
                assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
            });
            assertThat(jdbc.queryForObject("SELECT count(*) FROM moderation.report WHERE target_id=99991 AND reporter_id=99992", Long.class)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM moderation.report WHERE target_id=99991 AND reporter_id=99992");
            jdbc.update("DELETE FROM identity.user_account WHERE id=99992");
        }
    }

    @Test
    void concurrentMuteRenewalsLeaveOnlyOneActiveRecord() throws Exception {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var adapter = new JdbcUserSanctionAdapter(new NamedParameterJdbcTemplate(source));
        var proxy = new ProxyFactory(new UserSanctionService(
                adapter, mock(IdentityAccountDirectory.class), ModerationNotificationPort.NOOP));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
        var service = (UserSanctionService) proxy.getProxy();
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                VALUES(99993,'sanction-target','x','USER',1,now(),now(),0,0),
                      (99994,'sanction-operator','x','EDITOR',1,now(),now(),0,0)
                """);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> mute = () -> {
                start.await();
                service.mute(99993, 99994, 1, "probe");
                return null;
            };
            var first = pool.submit(mute);
            var second = pool.submit(mute);
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM moderation.user_sanction WHERE user_id=99993 AND revoked_at IS NULL",
                    Long.class)).isEqualTo(1);
            assertThat(service.findMutedUserIds(java.util.List.of(99993L, 99995L))).containsExactly(99993L);
        } finally {
            jdbc.update("DELETE FROM moderation.user_sanction WHERE user_id=99993");
            jdbc.update("DELETE FROM identity.user_account WHERE id IN (99993,99994)");
        }
    }
}
