package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFactRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccount;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntryRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccountRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecordRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRepository;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B15：成长统计的完成度查询改为分组 COUNT——查询次数固定为 2（当日 + 全历史），
 * 与任务规则数量无关；日/一次性任务的窗口语义保持不变。
 */
class UserGrowthStatsBatchQueryTest {
    private UserGrowthService service;
    private UserGrowthAccountRepository growthAccounts;
    private LevelRuleRepository levels;
    private TaskRuleRepository tasks;
    private RewardFactRepository rewardFacts;

    @BeforeEach
    void setUp() {
        growthAccounts = mock(UserGrowthAccountRepository.class);
        levels = mock(LevelRuleRepository.class);
        tasks = mock(TaskRuleRepository.class);
        rewardFacts = mock(RewardFactRepository.class);
        BusinessTimeProvider time = new BusinessTimeProvider(
                Clock.fixed(Instant.parse("2026-07-28T12:00:00Z"), ZoneId.of("UTC")),
                ZoneId.of("Asia/Shanghai")
        );
        service = new UserGrowthService(growthAccounts, mock(UserWalletService.class),
                levels, tasks, mock(SignInConfigRepository.class),
                mock(UserSignInRepository.class), mock(UserSignInRecordRepository.class),
                mock(ExperienceEntryRepository.class), rewardFacts, time);

        UserGrowthAccount account = new UserGrowthAccount();
        account.setUserId(7L);
        account.setLevel(3);
        account.setExperience(120L);
        when(growthAccounts.findById(7L)).thenReturn(Optional.of(account));
        when(levels.findAllByOrderByLevelAsc()).thenReturn(List.of());
    }

    private static TaskRule task(String code, String type, int dailyLimit) {
        TaskRule rule = new TaskRule();
        rule.setTaskCode(code);
        rule.setType(type);
        rule.setDailyLimit(dailyLimit);
        rule.setIsActive(true);
        rule.setName(code);
        return rule;
    }

    private static RewardFactRepository.TaskCompletion completion(String code, long done) {
        return new RewardFactRepository.TaskCompletion() {
            @Override public String getTaskCode() { return code; }
            @Override public long getDone() { return done; }
        };
    }

    @Test
    void statsIssueExactlyTwoGroupedCountQueriesRegardlessOfTaskCount() {
        // 10 个活跃任务（7 日任务 + 3 一次性任务）：分组改造后查询数恒为 2。
        List<TaskRule> rules = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) rules.add(task("DAILY_" + i, "DAILY", 1));
        for (int i = 0; i < 3; i++) rules.add(task("ONCE_" + i, "ONCE", 1));
        when(tasks.findAll()).thenReturn(rules);
        when(rewardFacts.countByTaskSince(anyLong(), any(Instant.class))).thenReturn(List.of());

        service.getUserGrowthStats(7L);

        verify(rewardFacts, times(2)).countByTaskSince(anyLong(), any(Instant.class));
        verify(rewardFacts, never())
                .countByUserIdAndTaskCodeAndCreatedAtAfter(anyLong(), any(), any());
    }

    @Test
    void dailyTasksReadFromTodayWindowAndOnceTasksFromHistory() {
        when(tasks.findAll()).thenReturn(List.of(
                task("DAILY_LOGIN", "DAILY", 2),
                task("ONCE_REGISTER", "ONCE", 1)
        ));
        Instant todayStart = Instant.parse("2026-07-27T16:00:00Z"); // Asia/Shanghai 2026-07-28 00:00
        when(rewardFacts.countByTaskSince(7L, todayStart)).thenReturn(List.of(
                completion("DAILY_LOGIN", 1)
        ));
        when(rewardFacts.countByTaskSince(7L, Instant.parse("2000-01-01T00:00:00Z")))
                .thenReturn(List.of(completion("ONCE_REGISTER", 1)));

        var stats = service.getUserGrowthStats(7L);

        var daily = stats.getDailyTasks().getFirst();
        assertThat(daily.getName()).isEqualTo("DAILY_LOGIN");
        assertThat(daily.getDoneCount()).isEqualTo(1);
        assertThat(daily.isFinished()).isFalse(); // limit 2, done 1
        var once = stats.getOnceTasks().getFirst();
        assertThat(once.getName()).isEqualTo("ONCE_REGISTER");
        assertThat(once.getDoneCount()).isEqualTo(1);
        assertThat(once.isFinished()).isTrue();
    }

    @Test
    void tasksWithoutCompletionRowsDefaultToZero() {
        when(tasks.findAll()).thenReturn(List.of(task("DAILY_LOGIN", "DAILY", 1)));
        when(rewardFacts.countByTaskSince(anyLong(), any(Instant.class))).thenReturn(List.of());

        var stats = service.getUserGrowthStats(7L);

        assertThat(stats.getDailyTasks().getFirst().getDoneCount()).isZero();
        assertThat(stats.getDailyTasks().getFirst().isFinished()).isFalse();
    }
}
