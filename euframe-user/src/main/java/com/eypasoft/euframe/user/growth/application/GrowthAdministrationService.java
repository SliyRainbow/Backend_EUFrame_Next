package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.GrowthAdministration;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRulePersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class GrowthAdministrationService implements GrowthAdministration {
    private final GrowthRulePersistencePort rules;
    private final UserGrowthUseCase growth;

    public GrowthAdministrationService(GrowthRulePersistencePort rules, UserGrowthUseCase growth) {
        this.rules = rules;
        this.growth = growth;
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Level> getAllLevels() { return rules.levels(); }

    @Override
    @Transactional
    public void saveLevel(GrowthRuleDTO.Level rule) { rules.saveLevel(rule); }

    @Override
    @Transactional
    public void deleteLevel(Long id) { rules.deleteLevel(id); }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Task> getAllTasks() { return rules.tasks(); }

    @Override
    @Transactional
    public void saveTask(GrowthRuleDTO.Task rule) { rules.saveTask(rule); }

    @Override
    @Transactional
    public void deleteTask(Long id) { rules.deleteTask(id); }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.SignIn> getSignInConfigs() { return rules.signInConfigs(); }

    @Override
    @Transactional
    public void updateSignInConfigs(List<GrowthRuleDTO.SignIn> configs) {
        if (configs == null || configs.isEmpty() || configs.size() > 31
                || configs.stream().anyMatch(config -> config == null || config.dayNumber() == null
                    || config.dayNumber() < 1 || config.dayNumber() > 31
                    || config.rewardPoints() != null && config.rewardPoints() < 0
                    || config.rewardExp() != null && config.rewardExp() < 0)
                || configs.stream().map(GrowthRuleDTO.SignIn::dayNumber).distinct().count() != configs.size()) {
            throw new BusinessException(400, "api.invalid_request", "签到配置无效或存在重复天数");
        }
        rules.replaceSignInConfigs(configs);
    }

    @Override
    public void adjustUser(Long userId, Integer amount, String type, String reason, String idempotencyKey, Long operatorUserId) {
        if ("POINTS".equalsIgnoreCase(type)) {
            growth.adminAdjust(userId, amount, 0, reason, idempotencyKey, operatorUserId);
            return;
        }
        if ("EXPERIENCE".equalsIgnoreCase(type)) {
            growth.adminAdjust(userId, 0, amount, reason, idempotencyKey, operatorUserId);
            return;
        }
        throw new BusinessException(400, "不支持的成长调整类型");
    }
}
