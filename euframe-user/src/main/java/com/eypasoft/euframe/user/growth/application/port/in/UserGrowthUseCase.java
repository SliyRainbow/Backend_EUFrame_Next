package com.eypasoft.euframe.user.growth.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.GrowthTaskExecutor;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.application.query.GrowthAccountSnapshot;
import com.eypasoft.euframe.user.growth.application.query.GrowthViews;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface UserGrowthUseCase extends GrowthTaskExecutor {
    void initializeAccount(Long userId);
    GrowthViews.UserGrowthStatsVO getUserGrowthStats(Long userId);
    PageResult<GrowthViews.ExpLogVO> getExperienceLogs(Long userId, PageWindow page);
    GrowthViews.SignInCalendarVO getSignInCalendar(Long userId, Integer year, Integer month);
    GrowthViews.SignInResultVO performSignIn(Long userId);
    void adminAdjust(Long userId, Integer points, Integer exp, String reason, String idempotencyKey, Long operatorUserId);
    List<GrowthRuleDTO.Level> getLevelRules();
    Map<Long, GrowthAccountSnapshot> getAccountSnapshots(Collection<Long> userIds);
    GrowthAccountSnapshot getAccountSnapshot(Long userId);
}
