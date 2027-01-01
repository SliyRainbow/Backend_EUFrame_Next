package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link AccessPassAgePolicy} 的边界条件单元测试。 */
class AccessPassAgePolicyTest {

    private static final long USER = 7L;

    @Test
    void returnsTrueWhenOneDayShortOfEighteenthBirthday() {
        BusinessClock clock = new FixedBusinessClock(Instant.parse("2026-10-05T08:00:00Z"));
        AccountBirthdayPort birthdays = userId -> Optional.of(LocalDate.of(2008, 10, 6));

        assertThat(AccessPassAgePolicy.isKnownMinor(birthdays, clock, USER)).isTrue();
    }

    @Test
    void returnsFalseOnExactEighteenthBirthday() {
        BusinessClock clock = new FixedBusinessClock(Instant.parse("2026-10-05T08:00:00Z"));
        AccountBirthdayPort birthdays = userId -> Optional.of(LocalDate.of(2008, 10, 5));

        assertThat(AccessPassAgePolicy.isKnownMinor(birthdays, clock, USER)).isFalse();
    }

    @Test
    void handlesLeapDayBirthdayAcrossNonLeapEighteenthYear() {
        AccountBirthdayPort birthdays = userId -> Optional.of(LocalDate.of(2008, 2, 29));
        BusinessClock dayBefore = new FixedBusinessClock(Instant.parse("2026-02-28T04:00:00Z"));
        BusinessClock dayAfter = new FixedBusinessClock(Instant.parse("2026-03-01T04:00:00Z"));

        assertThat(AccessPassAgePolicy.isKnownMinor(birthdays, dayBefore, USER)).isTrue();
        assertThat(AccessPassAgePolicy.isKnownMinor(birthdays, dayAfter, USER)).isFalse();
    }

    @Test
    void returnsFalseWhenBirthdayIsMissing() {
        BusinessClock clock = new FixedBusinessClock(Instant.parse("2026-10-05T08:00:00Z"));
        AccountBirthdayPort birthdays = userId -> Optional.empty();

        assertThat(AccessPassAgePolicy.isKnownMinor(birthdays, clock, USER)).isFalse();
    }
}
