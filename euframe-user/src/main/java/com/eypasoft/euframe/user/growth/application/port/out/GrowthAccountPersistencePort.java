package com.eypasoft.euframe.user.growth.application.port.out;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Account and sign-in facts; write operations join the caller's transaction and account lock. */
public interface GrowthAccountPersistencePort {
    boolean exists(Long userId);
    Optional<Account> find(Long userId);
    List<Account> findAll(Collection<Long> userIds);
    Optional<Account> lock(Long userId);
    void save(Account account);
    Optional<SignInState> signInState(Long userId);
    List<LocalDate> signedDates(Long userId, LocalDate from, LocalDate to);
    boolean signedOn(Long userId, LocalDate date);
    void recordSignIn(SignInFact fact);
    void saveSignInState(SignInState state);

    record Account(Long userId, int level, long experience, Long version) {
        public static Account empty(Long userId) { return new Account(userId, 1, 0, null); }
    }
    record SignInState(Long id, Long userId, int continueDays, LocalDate lastSignInDate) {
        public static SignInState empty(Long userId) { return new SignInState(null, userId, 0, null); }
    }
    record SignInFact(Long userId, LocalDate date, int cycleDay, int continueDays, int rewardPoints, int rewardExp) { }
}
