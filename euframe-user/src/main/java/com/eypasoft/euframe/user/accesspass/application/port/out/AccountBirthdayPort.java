package com.eypasoft.euframe.user.accesspass.application.port.out;

import java.time.LocalDate;
import java.util.Optional;

/** 买家资料里填的生日：成人分级的通行证不卖给按生日算未满 18 周岁的人。 */
public interface AccountBirthdayPort {

    /** 没填为空。 */
    Optional<LocalDate> birthdayOf(long userId);
}
