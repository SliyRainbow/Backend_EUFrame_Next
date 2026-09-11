package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.GrowthAdministration;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfig;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class GrowthAdministrationService implements GrowthAdministration {
    private final LevelRuleRepository levels;
    private final TaskRuleRepository tasks;
    private final SignInConfigRepository signInConfigs;
    private final UserGrowthService growth;

    public GrowthAdministrationService(
            LevelRuleRepository levels,
            TaskRuleRepository tasks,
            SignInConfigRepository signInConfigs,
            UserGrowthService growth
    ) {
        this.levels = levels;
        this.tasks = tasks;
        this.signInConfigs = signInConfigs;
        this.growth = growth;
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Level> getAllLevels() {
        return levels.findAllByOrderByLevelAsc().stream().map(GrowthAdministrationService::toDto).toList();
    }

    @Override
    @Transactional
    public void saveLevel(GrowthRuleDTO.Level rule) {
        levels.save(toEntity(rule));
    }

    @Override
    @Transactional
    public void deleteLevel(Long id) {
        levels.deleteById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Task> getAllTasks() {
        return tasks.findAll().stream().map(GrowthAdministrationService::toDto).toList();
    }

    @Override
    @Transactional
    public void saveTask(GrowthRuleDTO.Task rule) {
        tasks.save(toEntity(rule));
    }

    @Override
    @Transactional
    public void deleteTask(Long id) {
        tasks.deleteById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.SignIn> getSignInConfigs() {
        return signInConfigs.findAllByOrderByDayNumberAsc().stream()
                .map(GrowthAdministrationService::toDto)
                .toList();
    }

    @Override
    @Transactional
    public void updateSignInConfigs(List<GrowthRuleDTO.SignIn> configs) {
        signInConfigs.deleteAll();
        signInConfigs.saveAll(configs.stream().map(GrowthAdministrationService::toEntity).toList());
    }

    @Override
    public void adjustUser(
            Long userId,
            Integer amount,
            String type,
            String reason,
            String idempotencyKey,
            Long operatorUserId
    ) {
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

    private static GrowthRuleDTO.Level toDto(LevelRule entity) {
        return new GrowthRuleDTO.Level(entity.getId(), entity.getLevel(), entity.getMinExp(),
                entity.getName(), entity.getIcon(), entity.getPrivileges());
    }

    private static LevelRule toEntity(GrowthRuleDTO.Level rule) {
        LevelRule entity = new LevelRule();
        entity.setId(rule.id());
        entity.setLevel(rule.level());
        entity.setMinExp(rule.minExp());
        entity.setName(rule.name());
        entity.setIcon(rule.icon());
        entity.setPrivileges(rule.privileges());
        return entity;
    }

    private static GrowthRuleDTO.Task toDto(TaskRule entity) {
        return new GrowthRuleDTO.Task(entity.getId(), entity.getTaskCode(), entity.getName(),
                entity.getDescription(), entity.getExpReward(), entity.getPointsReward(),
                entity.getDailyLimit(), entity.getType(), entity.getIsActive());
    }

    private static TaskRule toEntity(GrowthRuleDTO.Task rule) {
        TaskRule entity = new TaskRule();
        entity.setId(rule.id());
        entity.setTaskCode(rule.taskCode());
        entity.setName(rule.name());
        entity.setDescription(rule.description());
        entity.setExpReward(rule.expReward());
        entity.setPointsReward(rule.pointsReward());
        entity.setDailyLimit(rule.dailyLimit());
        entity.setType(rule.type());
        entity.setIsActive(rule.isActive());
        return entity;
    }

    private static GrowthRuleDTO.SignIn toDto(SignInConfig entity) {
        return new GrowthRuleDTO.SignIn(entity.getId(), entity.getDayNumber(),
                entity.getRewardPoints(), entity.getRewardExp(), entity.getExtraReward(),
                entity.getIsCycleEnd());
    }

    private static SignInConfig toEntity(GrowthRuleDTO.SignIn rule) {
        SignInConfig entity = new SignInConfig();
        entity.setId(rule.id());
        entity.setDayNumber(rule.dayNumber());
        entity.setRewardPoints(rule.rewardPoints());
        entity.setRewardExp(rule.rewardExp());
        entity.setExtraReward(rule.extraReward());
        entity.setIsCycleEnd(rule.isCycleEnd());
        return entity;
    }
}
