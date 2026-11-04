package com.eypasoft.euframe.user.theme.domain;

/**
 * 配色：几个种子色，前端由它们推出整套色彩角色，浅色、深色各一套。
 * 各角色按固定的明暗取色，所以不论选什么颜色，字与底的对比度都与站点默认配色一样，选不出看不清的配色。
 *
 * @param primary   主色，必填
 * @param secondary 辅助色；空则由主色推出
 * @param tertiary  点缀色；空则由主色推出
 * @param neutral   底色倾向（背景、卡片带一点什么颜色）；空则由主色推出
 * @param contrast  对比度：越高，文字、边框与底色差得越开
 */
public record ThemePalette(String primary, String secondary, String tertiary, String neutral, Contrast contrast) {

    public ThemePalette {
        primary = ThemeValues.color(primary, "theme.primary_required", "请选一个主色");
        secondary = ThemeValues.optionalColor(secondary);
        tertiary = ThemeValues.optionalColor(tertiary);
        neutral = ThemeValues.optionalColor(neutral);
        contrast = contrast == null ? Contrast.STANDARD : contrast;
    }

    public enum Contrast { STANDARD, MEDIUM, HIGH }
}
