package com.eypasoft.euframe.content.application.port.out;

import java.time.LocalDate;

/**
 * 作品物化热度投影表的批量刷新端口。
 */
public interface ArticleTrendingScorePort {

    /**
     * 按指定业务日期批量重算并 upsert 全部作品的近期与历史热度分，返回处理的作品总数。
     */
    int refreshAll(LocalDate rankingDay);
}
