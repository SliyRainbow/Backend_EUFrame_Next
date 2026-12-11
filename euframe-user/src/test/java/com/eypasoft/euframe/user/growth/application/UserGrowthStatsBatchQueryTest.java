package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort.Account;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRulePersistencePort;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Daily and once-only task progress uses distinct bounded windows and grouped completion queries. */
class UserGrowthStatsBatchQueryTest {
    private UserGrowthService service;
    private GrowthAccountPersistencePort accounts;
    private GrowthRulePersistencePort rules;
    private GrowthRewardPersistencePort rewards;

    @BeforeEach
    void setUp() {
        accounts = mock(GrowthAccountPersistencePort.class);
        rules = mock(GrowthRulePersistencePort.class);
        rewards = mock(GrowthRewardPersistencePort.class);
        service = new UserGrowthService(accounts, mock(UserWalletService.class), rules, rewards,
                new BusinessTimeProvider(Clock.fixed(Instant.parse("2026-07-28T12:00:00Z"), ZoneId.of("UTC")), ZoneId.of("Asia/Shanghai")));
        when(accounts.find(7L)).thenReturn(Optional.of(new Account(7L, 1, 0, 0L)));
    }

    @Test
    void dailyAndOnceTasksUseTheirOwnCompletionWindows() {
        when(rules.tasks()).thenReturn(List.of(task("DAILY_LOGIN", "DAILY", 2), task("ONCE_REGISTER", "ONCE", 1)));
        when(rewards.taskCompletions(7L, Instant.parse("2026-07-27T16:00:00Z"))).thenReturn(Map.of("DAILY_LOGIN", 1L));
        when(rewards.taskCompletions(7L, Instant.parse("2000-01-01T00:00:00Z"))).thenReturn(Map.of("ONCE_REGISTER", 1L));
        var stats = service.getUserGrowthStats(7L);
        assertThat(stats.getDailyTasks().getFirst().getName()).isEqualTo("DAILY_LOGIN");
        assertThat(stats.getDailyTasks().getFirst().getDoneCount()).isEqualTo(1);
        assertThat(stats.getDailyTasks().getFirst().isFinished()).isFalse();
        assertThat(stats.getOnceTasks().getFirst().getName()).isEqualTo("ONCE_REGISTER");
        assertThat(stats.getOnceTasks().getFirst().getDoneCount()).isEqualTo(1);
        assertThat(stats.getOnceTasks().getFirst().isFinished()).isTrue();
    }

    @Test
    void tasksWithoutCompletionRowsDefaultToZero() {
        when(rules.tasks()).thenReturn(List.of(task("DAILY_LOGIN", "DAILY", 1)));
        var stats = service.getUserGrowthStats(7L);
        assertThat(stats.getDailyTasks().getFirst().getDoneCount()).isZero();
        assertThat(stats.getDailyTasks().getFirst().isFinished()).isFalse();
    }

    @Test
    void manyTasksStillReadTwoGroupedCompletionWindows() {
        when(rules.tasks()).thenReturn(java.util.stream.IntStream.range(0, 40)
                .mapToObj(index -> task("TASK_" + index, "DAILY", 1)).toList());
        assertThat(service.getUserGrowthStats(7L).getDailyTasks()).hasSize(40);
        verify(rewards, times(2)).taskCompletions(anyLong(), any(Instant.class));
        verify(rewards, never()).recentExperience(anyLong(), anyInt());
    }

    private static GrowthRuleDTO.Task task(String code, String type, int limit) {
        return new GrowthRuleDTO.Task(null, code, code, "", 5, 3, limit, type, true);
    }
}
