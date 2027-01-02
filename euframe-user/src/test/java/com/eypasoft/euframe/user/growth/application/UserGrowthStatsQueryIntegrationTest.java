package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntryRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthAccountAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthRewardAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthRuleAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFactRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccount;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccountRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecordRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRepository;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort.TaskCompletionSummary;
import com.eypasoft.euframe.user.growth.application.query.GrowthViews;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Verifies {@link UserGrowthService#getUserGrowthStats(Long)} issues a single conditional-aggregation
 * query against {@code growth.reward_fact} scoped to active task codes, excluding {@code task_code IS NULL}
 * rows while preserving exact daily and lifetime completion counts.
 */
class UserGrowthStatsQueryIntegrationTest {
    private static final long USER = 9_879_601L;
    private static final String DAILY_CODE = "STATS_DAILY_PROBE";
    private static final String ONCE_CODE = "STATS_ONCE_PROBE";
    private static final String INACTIVE_CODE = "STATS_INACTIVE_PROBE";
    private static final Instant NOW = Instant.parse("2026-07-28T12:00:00Z");
    private static final Instant START_OF_TODAY = Instant.parse("2026-07-27T16:00:00Z");

    private JdbcTemplate jdbc;
    private final List<String> executedSql = new ArrayList<>();
    private LocalContainerEntityManagerFactoryBean factory;
    private JpaGrowthRewardAdapter rewards;
    private UserGrowthService service;

    @BeforeEach
    void setUp() {
        DataSource rawDataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(rawDataSource);
        DataSource recordingDataSource = recordingDataSource(rawDataSource, executedSql);
        cleanup();

        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                VALUES (?,'growth-stats-probe','x','USER',1,now(),now(),0,0)
                """, USER);
        jdbc.update("""
                INSERT INTO growth.task_rule(task_code,name,description,exp_reward,points_reward,daily_limit,type,is_active)
                VALUES (?,'Daily Probe','Daily probe task',5,3,3,'DAILY',true),
                       (?,'Once Probe','Once probe task',10,10,2,'ONCE',true),
                       (?,'Inactive Probe','Inactive probe task',5,5,1,'DAILY',false)
                """, DAILY_CODE, ONCE_CODE, INACTIVE_CODE);

        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(recordingDataSource);
        factory.setPackagesToScan(UserGrowthAccount.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();

        var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        var accounts = new JpaGrowthAccountAdapter(
                repositories.getRepository(UserGrowthAccountRepository.class),
                repositories.getRepository(UserSignInRepository.class),
                repositories.getRepository(UserSignInRecordRepository.class));
        var rules = new JpaGrowthRuleAdapter(
                repositories.getRepository(LevelRuleRepository.class),
                repositories.getRepository(TaskRuleRepository.class),
                repositories.getRepository(SignInConfigRepository.class));
        rewards = new JpaGrowthRewardAdapter(
                repositories.getRepository(RewardFactRepository.class),
                repositories.getRepository(ExperienceEntryRepository.class));
        var manager = new JpaTransactionManager(factory.getObject());
        manager.setDataSource(recordingDataSource);
        var time = new BusinessTimeProvider(Clock.fixed(NOW, ZoneId.of("UTC")), ZoneId.of("Asia/Shanghai"));
        var proxy = new ProxyFactory(new UserGrowthService(accounts, mock(UserWalletService.class), rules, rewards, time));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (UserGrowthService) proxy.getProxy();
        service.initializeAccount(USER);
    }

    @AfterEach
    void tearDown() {
        cleanup();
        if (factory != null) factory.destroy();
    }

    @Test
    void getUserGrowthStatsIssuesOneScopedRewardQueryExcludingNullTaskCodes() {
        Instant yesterday = START_OF_TODAY.minusSeconds(3600);
        Instant todayBoundary = START_OF_TODAY;
        Instant todayLater = START_OF_TODAY.plusSeconds(7200);

        // Active daily task: 1 yesterday, 2 today (including exact startOfToday boundary) -> todayDone=2, totalDone=3
        insertRewardFact("TASK_REWARD", "probe:daily:1", DAILY_CODE, yesterday);
        insertRewardFact("TASK_REWARD", "probe:daily:2", DAILY_CODE, todayBoundary);
        insertRewardFact("TASK_REWARD", "probe:daily:3", DAILY_CODE, todayLater);

        // Active once task: 1 yesterday, 1 today -> todayDone=1, totalDone=2
        insertRewardFact("TASK_REWARD", "probe:once:1", ONCE_CODE, yesterday);
        insertRewardFact("TASK_REWARD", "probe:once:2", ONCE_CODE, todayLater);

        // Inactive task, non-task rewards, and task_code IS NULL rows that must be excluded
        insertRewardFact("TASK_REWARD", "probe:inactive:1", INACTIVE_CODE, todayLater);
        insertRewardFact("SIGN_IN", "probe:signin:null:1", null, yesterday);
        insertRewardFact("SIGN_IN", "probe:signin:null:2", null, todayLater);
        insertRewardFact("ADMIN_ADJUST", "probe:admin:1", "ADMIN_ADJUST", todayLater);

        executedSql.clear();
        GrowthViews.UserGrowthStatsVO stats = service.getUserGrowthStats(USER);

        List<String> rewardQueries = executedSql.stream()
                .map(sql -> sql.toLowerCase(Locale.ROOT))
                .filter(sql -> sql.contains("reward_fact"))
                .toList();
        assertThat(rewardQueries).hasSize(1);
        assertThat(rewardQueries.getFirst()).contains("task_code in");
        assertThat(rewardQueries.getFirst()).contains("case when");

        GrowthViews.TaskProgressVO dailyTask = stats.getDailyTasks().stream()
                .filter(t -> "Daily Probe".equals(t.getName()))
                .findFirst()
                .orElseThrow();
        assertThat(dailyTask.getDoneCount()).isEqualTo(2);
        assertThat(dailyTask.getTotalCount()).isEqualTo(3);
        assertThat(dailyTask.isFinished()).isFalse();

        GrowthViews.TaskProgressVO onceTask = stats.getOnceTasks().stream()
                .filter(t -> "Once Probe".equals(t.getName()))
                .findFirst()
                .orElseThrow();
        assertThat(onceTask.getDoneCount()).isEqualTo(2);
        assertThat(onceTask.getTotalCount()).isEqualTo(2);
        assertThat(onceTask.isFinished()).isTrue();

        assertThat(stats.getDailyTasks()).noneMatch(t -> "Inactive Probe".equals(t.getName()));
        assertThat(stats.getOnceTasks()).noneMatch(t -> "Inactive Probe".equals(t.getName()));

        // Verify direct adapter contract matches legacy today/total counts and excludes null/unrequested task codes
        executedSql.clear();
        Map<String, TaskCompletionSummary> summaries = rewards.taskCompletionSummaries(
                USER, List.of(DAILY_CODE, ONCE_CODE), START_OF_TODAY);
        assertThat(summaries).containsExactlyInAnyOrderEntriesOf(Map.of(
                DAILY_CODE, new TaskCompletionSummary(2L, 3L),
                ONCE_CODE, new TaskCompletionSummary(1L, 2L)));
        assertThat(executedSql).hasSize(1);

        // Verify empty taskCodes short-circuits without hitting the database
        executedSql.clear();
        assertThat(rewards.taskCompletionSummaries(USER, List.of(), START_OF_TODAY)).isEmpty();
        assertThat(executedSql).isEmpty();
    }

    private void insertRewardFact(String businessType, String businessKey, String taskCode, Instant createdAt) {
        jdbc.update("""
                INSERT INTO growth.reward_fact(
                    user_id, business_type, business_key, task_code,
                    experience_amount, points_amount, operator_user_id, description, created_at
                ) VALUES (?, ?, ?, ?, 5, 3, NULL, 'probe', ?)
                """, USER, businessType, businessKey, taskCode, Timestamp.from(createdAt));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM growth.reward_fact WHERE user_id = ?", USER);
        jdbc.update("DELETE FROM growth.experience_entry WHERE user_id = ?", USER);
        jdbc.update("DELETE FROM growth.user_growth_account WHERE user_id = ?", USER);
        jdbc.update("DELETE FROM growth.task_rule WHERE task_code IN (?, ?, ?)", DAILY_CODE, ONCE_CODE, INACTIVE_CODE);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER);
    }

    private static DataSource recordingDataSource(DataSource delegate, List<String> sqlLog) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection connection) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            && cArgs != null && cArgs.length > 0 && cArgs[0] instanceof String sql) {
                                        sqlLog.add(sql);
                                    }
                                    return cMethod.invoke(connection, cArgs);
                                });
                    }
                    return result;
                });
    }
}
