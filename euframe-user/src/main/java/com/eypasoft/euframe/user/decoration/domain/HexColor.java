package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;
import java.util.regex.Pattern;

/** 装扮的颜色统一存小写 #rrggbb：前端拼样式、库里的 {@code ck_catalog_item_color} 都只认这一种写法。 */
final class HexColor {

    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");

    private HexColor() {
    }

    static String normalize(String color) {
        String value = color == null ? "" : color.strip();
        if (!HEX.matcher(value).matches()) {
            throw new BusinessException(400, "decoration.color_invalid", "颜色要写成 #rrggbb");
        }
        return value.toLowerCase(Locale.ROOT);
    }
}
