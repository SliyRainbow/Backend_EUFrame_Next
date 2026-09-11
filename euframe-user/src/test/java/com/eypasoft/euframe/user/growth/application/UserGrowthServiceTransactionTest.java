package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntry;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFact;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccount;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecord;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntryRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFactRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccountRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecordRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRepository;
import com.eypasoft.euframe.user.growth.application.BusinessTimeProvider;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserGrowthServiceTransactionTest {
    private UserGrowthService service;
    private UserGrowthAccountRepository growthAccounts;
    private UserWalletService wallets;
    private LevelRuleRepository levels;
    private TaskRuleRepository tasks;
    private SignInConfigRepository signInConfigs;
    private UserSignInRepository signIns;
    private UserSignInRecordRepository signInRecords;
    private ExperienceEntryRepository experienceEntries;
    private RewardFactRepository rewardFacts;

    @BeforeEach
    void setUp() {
        growthAccounts = mock(UserGrowthAccountRepository.class);
        wallets = mock(UserWalletService.class);
        levels = mock(LevelRuleRepository.class);
        tasks = mock(TaskRuleRepository.class);
        signInConfigs = mock(SignInConfigRepository.class);
        signIns = mock(UserSignInRepository.class);
        signInRecords = mock(UserSignInRecordRepository.class);
        experienceEntries = mock(ExperienceEntryRepository.class);
        rewardFacts = mock(RewardFactRepository.class);
        BusinessTimeProvider time = new BusinessTimeProvider(
                Clock.fixed(Instant.parse("2026-07-28T12:00:00Z"), ZoneId.of("UTC")),
                ZoneId.of("Asia/Shanghai")
        );
        service = new UserGrowthService(growthAccounts, wallets, levels, tasks,
                signInConfigs, signIns, signInRecords, experienceEntries, rewardFacts, time);
        when(levels.findAllByOrderByMinExpDesc()).thenReturn(List.of());
    }

    @Test
    void taskLimitIsCheckedWhileHoldingTheGrowthAccountWriteLock() {
        UserGrowthAccount account = growthAccount(7L);
        when(tasks.findByTaskCode("DAILY_LOGIN")).thenReturn(task("DAILY_LOGIN", 1, 5, 3));
        when(growthAccounts.findByUserIdForUpdate(7L)).thenReturn(Optional.of(account));
        when(rewardFacts.countByUserIdAndTaskCodeAndCreatedAtAfter(anyLong(), anyString(), any(Instant.class)))
                .thenReturn(0L);

        service.executeTask(7L, "DAILY_LOGIN");

        assertThat(account.getExperience()).isEqualTo(5L);
        verify(growthAccounts).findByUserIdForUpdate(7L);
        verify(rewardFacts).saveAndFlush(any(RewardFact.class));
        verify(experienceEntries).save(any(ExperienceEntry.class));
        verify(wallets).creditPoints(anyLong(), org.mockito.ArgumentMatchers.eq(3L),
                anyString(), anyString(), any(), anyString());
        verify(growthAccounts).save(account);
    }

    @Test
    void taskAtLimitDoesNotWriteAnyRewardFact() {
        when(tasks.findByTaskCode("DAILY_LOGIN")).thenReturn(task("DAILY_LOGIN", 1, 5, 3));
        when(growthAccounts.findByUserIdForUpdate(7L)).thenReturn(Optional.of(growthAccount(7L)));
        when(rewardFacts.countByUserIdAndTaskCodeAndCreatedAtAfter(anyLong(), anyString(), any(Instant.class)))
                .thenReturn(1L);

        service.executeTask(7L, "DAILY_LOGIN");

        verify(rewardFacts, never()).saveAndFlush(any());
        verify(experienceEntries, never()).save(any());
        verify(wallets, never()).creditPoints(anyLong(), anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void signInFactIsFlushedBeforeRewardAndAllWritesShareTheCallerTransaction() {
        UserGrowthAccount account = growthAccount(7L);
        when(growthAccounts.findByUserIdForUpdate(7L)).thenReturn(Optional.of(account));
        when(signIns.findByUserId(7L)).thenReturn(Optional.empty());
        when(signInRecords.existsByUserIdAndSignInDate(anyLong(), any())).thenReturn(false);
        when(signInConfigs.findAllByOrderByDayNumberAsc()).thenReturn(List.of());

        service.performSignIn(7L);

        InOrder order = inOrder(signInRecords, signIns, rewardFacts);
        order.verify(signInRecords).saveAndFlush(any(UserSignInRecord.class));
        order.verify(signIns).save(any());
        order.verify(rewardFacts).saveAndFlush(any(RewardFact.class));
        assertThat(account.getExperience()).isEqualTo(5L);
        verify(wallets).creditPoints(anyLong(), org.mockito.ArgumentMatchers.eq(5L),
                anyString(), anyString(), any(), anyString());
    }

    private static UserGrowthAccount growthAccount(long userId) {
        UserGrowthAccount account = UserGrowthAccount.empty(userId);
        account.setLevel(1);
        account.setExperience(0L);
        return account;
    }

    private static TaskRule task(String code, int limit, int exp, int points) {
        TaskRule task = new TaskRule();
        task.setTaskCode(code);
        task.setName(code);
        task.setType("DAILY");
        task.setDailyLimit(limit);
        task.setExpReward(exp);
        task.setPointsReward(points);
        task.setIsActive(true);
        return task;
    }
}
