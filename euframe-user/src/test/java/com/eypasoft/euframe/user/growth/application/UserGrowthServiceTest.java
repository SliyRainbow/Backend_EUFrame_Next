package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort.Account;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort.ExperienceLog;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort.Reward;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRulePersistencePort;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tests reward rules and persistence ordering; real transactions have separate integration coverage. */
class UserGrowthServiceTest {
    private UserGrowthService service;
    private GrowthAccountPersistencePort accounts;
    private GrowthRulePersistencePort rules;
    private GrowthRewardPersistencePort rewards;
    private UserWalletService wallets;

    @BeforeEach
    void setUp() {
        accounts = mock(GrowthAccountPersistencePort.class);
        rules = mock(GrowthRulePersistencePort.class);
        rewards = mock(GrowthRewardPersistencePort.class);
        wallets = mock(UserWalletService.class);
        service = new UserGrowthService(accounts, wallets, rules, rewards,
                new BusinessTimeProvider(Clock.fixed(Instant.parse("2026-07-28T12:00:00Z"), ZoneId.of("UTC")), ZoneId.of("Asia/Shanghai")));
        when(accounts.lock(7L)).thenReturn(Optional.of(new Account(7L, 1, 0, 0L)));
    }

    @Test
    void taskLimitIsCheckedWhileHoldingTheGrowthAccountWriteLock() {
        when(rules.task("DAILY_LOGIN")).thenReturn(Optional.of(task("DAILY_LOGIN", 1, 5, 3)));
        service.executeTask(7L, "DAILY_LOGIN");
        var order = inOrder(accounts, rewards);
        order.verify(accounts).lock(7L);
        order.verify(rewards).completedTaskCount(7L, "DAILY_LOGIN", Instant.parse("2026-07-27T16:00:00Z"));
        verify(accounts).save(new Account(7L, 1, 5, 0L));
        verify(wallets).creditPoints(7L, 3L, "TASK_REWARD", "TASK:DAILY_LOGIN:2026-07-28:1", null, "DAILY_LOGIN");
    }

    @Test
    void taskAtLimitLeavesFactsAndBalancesUnchanged() {
        when(rules.task("DAILY_LOGIN")).thenReturn(Optional.of(task("DAILY_LOGIN", 1, 5, 3)));
        when(rewards.completedTaskCount(anyLong(), anyString(), any(Instant.class))).thenReturn(1L);
        service.executeTask(7L, "DAILY_LOGIN");
        verify(rewards, never()).record(any());
        verify(rewards, never()).appendExperience(any());
        verify(accounts, never()).save(any());
        verify(wallets, never()).creditPoints(anyLong(), anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void signInFactAndStatePrecedeTheReward() {
        service.performSignIn(7L);
        var order = inOrder(accounts, rewards);
        order.verify(accounts).recordSignIn(any());
        order.verify(accounts).saveSignInState(any());
        order.verify(rewards).record(any());
        verify(accounts).save(new Account(7L, 1, 5, 0L));
        verify(wallets).creditPoints(7L, 5L, "SIGN_IN", "SIGN_IN:2026-07-28", null, "每日签到");
    }

    @Test
    void identicalAdministrativeRetryDoesNotCreditAgain() {
        when(rewards.find(7L, "ADMIN_GROWTH:retry")).thenReturn(Optional.of(
                new Reward(7L, "ADMIN_ADJUST", "ADMIN_GROWTH:retry", "ADMIN_ADJUST", 5, 3, 9L, "same")));
        service.adminAdjust(7L, 3, 5, "same", "retry", 9L);
        verify(rewards, never()).record(any());
        verify(accounts, never()).save(any());
        verify(wallets, never()).creditPoints(anyLong(), anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void administrativeRetryWithDifferentPayloadReturnsConflict() {
        when(rewards.find(7L, "ADMIN_GROWTH:retry")).thenReturn(Optional.of(
                new Reward(7L, "ADMIN_ADJUST", "ADMIN_GROWTH:retry", "ADMIN_ADJUST", 5, 3, 9L, "same")));
        var error = assertThrows(BusinessException.class, () -> service.adminAdjust(7L, 4, 5, "same", "retry", 9L));
        assertThat(error.getStatus()).isEqualTo(409);
        verify(rewards, never()).record(any());
        verify(accounts, never()).save(any());
        verify(wallets, never()).creditPoints(anyLong(), anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void invalidCalendarMonthIsADeclaredBusinessFailure() {
        var error = assertThrows(BusinessException.class, () -> service.getSignInCalendar(7L, 2026, 13));
        assertThat(error.getStatus()).isEqualTo(400);
    }

    @Test
    void calendarRewardPreviewRestartsAfterAnInterruptedStreak() {
        when(rules.signInConfigs()).thenReturn(java.util.List.of(
                new GrowthRuleDTO.SignIn(1L, 1, 5, 5, null, false),
                new GrowthRuleDTO.SignIn(2L, 2, 20, 20, null, true)));
        when(accounts.signInState(7L)).thenReturn(Optional.of(
                new GrowthAccountPersistencePort.SignInState(1L, 7L, 1, java.time.LocalDate.of(2026, 7, 26))));
        var calendar = service.getSignInCalendar(7L, 2026, 7);
        assertThat(calendar.getNextCycleDay()).isEqualTo(1);
        assertThat(calendar.getNextRewardPoints()).isEqualTo(5);
        when(accounts.signInState(7L)).thenReturn(Optional.of(
                new GrowthAccountPersistencePort.SignInState(1L, 7L, 1, java.time.LocalDate.of(2026, 7, 27))));
        assertThat(service.getSignInCalendar(7L, 2026, 7).getNextCycleDay()).isEqualTo(2);
    }

    @Test
    void experienceLogsQueryUsesThirtyDayRetentionWindowAndFormatsBusinessZoneMinutes() {
        when(accounts.find(7L)).thenReturn(Optional.of(new Account(7L, 2, 120, 0L)));
        PageWindow window = new PageWindow(0, 10);
        Instant expectedCutoff = Instant.parse("2026-06-28T12:00:00Z");
        when(rewards.experienceLogs(7L, expectedCutoff, window)).thenReturn(PageResult.of(
                List.of(new ExperienceLog("每日签到", 5L, Instant.parse("2026-07-28T01:30:00Z"))),
                window,
                1L
        ));

        var page = service.getExperienceLogs(7L, window);
        assertThat(page.totalElements()).isEqualTo(1L);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().getFirst().getDescription()).isEqualTo("每日签到");
        assertThat(page.content().getFirst().getChangeExp()).isEqualTo(5L);
        assertThat(page.content().getFirst().getCreateTime()).isEqualTo("2026-07-28 09:30");
    }

    @Test
    void retentionJobPurgesExpiredExperienceEntriesUntilPartialBatch() {
        BusinessTimeProvider fixedTime = new BusinessTimeProvider(
                Clock.fixed(Instant.parse("2026-07-28T12:00:00Z"), ZoneId.of("UTC")),
                ZoneId.of("Asia/Shanghai"));
        ScheduledTaskRunner runner = mock(ScheduledTaskRunner.class);
        when(runner.tryRun(anyString(), any(Duration.class), any(Runnable.class))).thenAnswer(invocation -> {
            invocation.<Runnable>getArgument(2).run();
            return true;
        });
        Instant expectedCutoff = Instant.parse("2026-06-28T12:00:00Z");
        when(rewards.deleteExperienceBefore(expectedCutoff, ExperienceLogRetentionJob.PURGE_BATCH_SIZE))
                .thenReturn(ExperienceLogRetentionJob.PURGE_BATCH_SIZE, 42);

        ExperienceLogRetentionJob job = new ExperienceLogRetentionJob(rewards, fixedTime, runner, 30);
        job.purgeExpired();

        verify(rewards, org.mockito.Mockito.times(2))
                .deleteExperienceBefore(expectedCutoff, ExperienceLogRetentionJob.PURGE_BATCH_SIZE);
    }

    private static GrowthRuleDTO.Task task(String code, int limit, int exp, int points) {
        return new GrowthRuleDTO.Task(null, code, code, "", exp, points, limit, "DAILY", true);
    }
}
