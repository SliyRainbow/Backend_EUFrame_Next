package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.user.api.GrowthAdministration;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AdminGrowthService {
    private final GrowthAdministration growth;

    public AdminGrowthService(GrowthAdministration growth) {
        this.growth = growth;
    }

    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Level> getAllLevels() {
        return growth.getAllLevels();
    }

    public void saveLevel(GrowthRuleDTO.Level rule) {
        growth.saveLevel(rule);
    }

    public void deleteLevel(Long id) {
        growth.deleteLevel(id);
    }

    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Task> getAllTasks() {
        return growth.getAllTasks();
    }

    public void saveTask(GrowthRuleDTO.Task rule) {
        growth.saveTask(rule);
    }

    public void deleteTask(Long id) {
        growth.deleteTask(id);
    }

    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.SignIn> getSignInConfigs() {
        return growth.getSignInConfigs();
    }

    public void updateSignInConfigs(List<GrowthRuleDTO.SignIn> configs) {
        growth.updateSignInConfigs(configs);
    }

    public void adjustUser(
            Long userId,
            Integer amount,
            String type,
            String reason,
            String idempotencyKey,
            Long operatorUserId
    ) {
        growth.adjustUser(userId, amount, type, reason, idempotencyKey, operatorUserId);
    }
}
