package com.eypasoft.euframe.user.accesspass.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * 通行证放开的最高内容分级。声明顺序即高低：高的覆盖低的。
 *
 * <p>没有 GENERAL：站点默认就至少是全年龄，发全年龄的通行证没有意义。
 * 取值与 {@code ck_content_access_pass_rating}、套餐与购买记录上的 CHECK 一致。</p>
 */
public enum PassRating {
    TEEN,
    MATURE,
    ADULT;

    public static Optional<PassRating> parse(String raw) {
        if (raw == null) return Optional.empty();
        String value = raw.strip().toUpperCase(Locale.ROOT);
        for (PassRating rating : values()) {
            if (rating.name().equals(value)) return Optional.of(rating);
        }
        return Optional.empty();
    }

    public boolean outranks(PassRating other) {
        return ordinal() > other.ordinal();
    }

    /** 成人指导与仅限成人：只卖给声明已满 18 周岁的人。 */
    public boolean adultsOnly() {
        return this != TEEN;
    }
}
