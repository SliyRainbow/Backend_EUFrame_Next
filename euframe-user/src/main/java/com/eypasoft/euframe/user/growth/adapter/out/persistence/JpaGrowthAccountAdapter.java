package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Objects;

@Repository
public class JpaGrowthAccountAdapter implements GrowthAccountPersistencePort {
    private final UserGrowthAccountRepository accounts;
    private final UserSignInRepository states;
    private final UserSignInRecordRepository records;

    public JpaGrowthAccountAdapter(UserGrowthAccountRepository accounts, UserSignInRepository states, UserSignInRecordRepository records) {
        this.accounts = accounts;
        this.states = states;
        this.records = records;
    }

    @Override public boolean exists(Long userId) { return accounts.existsById(userId); }
    @Override public Optional<Account> find(Long userId) { return accounts.findById(userId).map(this::view); }
    @Override public List<Account> findAll(Collection<Long> userIds) { return accounts.findAllById(userIds).stream().map(this::view).toList(); }
    @Override public Optional<Account> lock(Long userId) { return accounts.findByUserIdForUpdate(userId).map(this::view); }

    @Override
    public void save(Account account) {
        var entity = account.version() == null ? UserGrowthAccount.empty(account.userId()) : accounts.findById(account.userId())
                .orElseThrow(() -> new BusinessException(404, "api.not_found", "用户成长账户不存在"));
        if (account.version() != null && !Objects.equals(account.version(), entity.getVersion())) {
            throw new BusinessException(409, "api.conflict", "成长账户已变化，请重试");
        }
        entity.setLevel(account.level());
        entity.setExperience(account.experience());
        accounts.save(entity);
    }

    @Override
    public Optional<SignInState> signInState(Long userId) {
        return states.findByUserId(userId).map(state -> new SignInState(state.getId(), state.getUserId(),
                state.getContinueDays() == null ? 0 : state.getContinueDays(), state.getLastSignInDate()));
    }

    @Override
    public List<LocalDate> signedDates(Long userId, LocalDate from, LocalDate to) {
        return records.findByUserIdAndSignInDateBetween(userId, from, to).stream().map(UserSignInRecord::getSignInDate).toList();
    }
    @Override public boolean signedOn(Long userId, LocalDate date) { return records.existsByUserIdAndSignInDate(userId, date); }

    @Override
    public void recordSignIn(SignInFact fact) {
        var entity = new UserSignInRecord();
        entity.setUserId(fact.userId());
        entity.setSignInDate(fact.date());
        entity.setCycleDay(fact.cycleDay());
        entity.setContinueDays(fact.continueDays());
        entity.setRewardPoints(fact.rewardPoints());
        entity.setRewardExp(fact.rewardExp());
        records.saveAndFlush(entity);
    }

    @Override
    public void saveSignInState(SignInState state) {
        var entity = state.id() == null ? new UserSignIn() : states.findById(state.id())
                .orElseThrow(() -> new BusinessException(409, "api.conflict", "签到状态已变化，请重试"));
        if (entity.getUserId() != null && !Objects.equals(entity.getUserId(), state.userId())) {
            throw new BusinessException(409, "api.conflict", "签到状态不属于当前用户");
        }
        entity.setUserId(state.userId());
        entity.setContinueDays(state.continueDays());
        entity.setLastSignInDate(state.lastSignInDate());
        states.save(entity);
    }

    private Account view(UserGrowthAccount entity) {
        return new Account(entity.getUserId(), entity.getLevel(), entity.getExperience(), entity.getVersion());
    }
}
