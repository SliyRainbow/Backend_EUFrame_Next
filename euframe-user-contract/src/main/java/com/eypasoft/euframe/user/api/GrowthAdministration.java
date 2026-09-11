package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.user.dto.GrowthRuleDTO;

import java.util.List;

/** Administrative boundary for growth rules and manual growth adjustments. */
public interface GrowthAdministration {
    List<GrowthRuleDTO.Level> getAllLevels();
    void saveLevel(GrowthRuleDTO.Level rule);
    void deleteLevel(Long id);
    List<GrowthRuleDTO.Task> getAllTasks();
    void saveTask(GrowthRuleDTO.Task rule);
    void deleteTask(Long id);
    List<GrowthRuleDTO.SignIn> getSignInConfigs();
    void updateSignInConfigs(List<GrowthRuleDTO.SignIn> configs);
    void adjustUser(Long userId, Integer amount, String type, String reason,
                    String idempotencyKey, Long operatorUserId);
}
