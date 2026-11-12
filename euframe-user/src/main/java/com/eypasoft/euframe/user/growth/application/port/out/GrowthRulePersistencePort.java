package com.eypasoft.euframe.user.growth.application.port.out;

import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.domain.LevelThreshold;

import java.util.List;
import java.util.Optional;

/** Shared growth configuration read by reward use cases and maintained by administration. */
public interface GrowthRulePersistencePort {
    List<GrowthRuleDTO.Level> levels();
    List<LevelThreshold> levelThresholds();
    List<GrowthRuleDTO.Task> tasks();
    Optional<GrowthRuleDTO.Task> task(String code);
    List<GrowthRuleDTO.SignIn> signInConfigs();
    void saveLevel(GrowthRuleDTO.Level level);
    void deleteLevel(Long id);
    void saveTask(GrowthRuleDTO.Task task);
    void deleteTask(Long id);
    void replaceSignInConfigs(List<GrowthRuleDTO.SignIn> configs);
}
