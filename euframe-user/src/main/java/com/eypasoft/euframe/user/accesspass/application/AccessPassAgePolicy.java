package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;

import java.time.Period;

/** 通行证未成年人年龄校验策略：按资料登记的生日与业务时钟当前日期计算周岁，未满 18 周岁视为已知未成年人。 */
final class AccessPassAgePolicy {

    static final int ADULT_AGE = 18;

    private AccessPassAgePolicy() {
    }

    static boolean isKnownMinor(AccountBirthdayPort birthdays, BusinessClock clock, long userId) {
        return birthdays.birthdayOf(userId)
                .map(birthday -> Period.between(birthday, clock.today()).getYears() < ADULT_AGE)
                .orElse(false);
    }
}
