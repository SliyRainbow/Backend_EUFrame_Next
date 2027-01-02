package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRulePersistencePort;
import com.eypasoft.euframe.user.growth.domain.LevelThreshold;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class JpaGrowthRuleAdapter implements GrowthRulePersistencePort {
    private final LevelRuleRepository levels;
    private final TaskRuleRepository tasks;
    private final SignInConfigRepository signInConfigs;

    public JpaGrowthRuleAdapter(LevelRuleRepository levels, TaskRuleRepository tasks, SignInConfigRepository signInConfigs) {
        this.levels = levels;
        this.tasks = tasks;
        this.signInConfigs = signInConfigs;
    }

    @Override
    @Cacheable(cacheNames = "growth-rules", key = "'levels'", sync = true)
    public List<GrowthRuleDTO.Level> levels() {
        return levels.findAllByOrderByLevelAsc().stream().map(JpaGrowthRuleAdapter::toDto).toList();
    }

    @Override
    @Cacheable(cacheNames = "growth-rules", key = "'level-thresholds'", sync = true)
    public List<LevelThreshold> levelThresholds() {
        return levels.findAllByOrderByMinExpDesc().stream().map(rule -> new LevelThreshold(rule.getLevel(), rule.getMinExp())).toList();
    }

    @Override
    @Cacheable(cacheNames = "growth-rules", key = "'tasks'", sync = true)
    public List<GrowthRuleDTO.Task> tasks() {
        return tasks.findAll().stream().map(JpaGrowthRuleAdapter::toDto).toList();
    }

    @Override
    @Cacheable(cacheNames = "growth-rules", key = "'task:' + #code", condition = "#code != null", unless = "#result == null")
    public Optional<GrowthRuleDTO.Task> task(String code) {
        return Optional.ofNullable(tasks.findByTaskCode(code)).map(JpaGrowthRuleAdapter::toDto);
    }

    @Override
    @Cacheable(cacheNames = "growth-rules", key = "'sign-in-configs'", sync = true)
    public List<GrowthRuleDTO.SignIn> signInConfigs() {
        return signInConfigs.findAllByOrderByDayNumberAsc().stream().map(JpaGrowthRuleAdapter::toDto).toList();
    }

    @Override
    @CacheEvict(cacheNames = "growth-rules", allEntries = true)
    public void saveLevel(GrowthRuleDTO.Level level) {
        levels.save(toEntity(level));
    }

    @Override
    @CacheEvict(cacheNames = "growth-rules", allEntries = true)
    public void deleteLevel(Long id) {
        levels.deleteById(id);
    }

    @Override
    @CacheEvict(cacheNames = "growth-rules", allEntries = true)
    public void saveTask(GrowthRuleDTO.Task task) {
        tasks.save(toEntity(task));
    }

    @Override
    @CacheEvict(cacheNames = "growth-rules", allEntries = true)
    public void deleteTask(Long id) {
        tasks.deleteById(id);
    }

    @Override
    @CacheEvict(cacheNames = "growth-rules", allEntries = true)
    public void replaceSignInConfigs(List<GrowthRuleDTO.SignIn> configs) {
        Map<Integer, SignInConfig> existing = signInConfigs.findAllForUpdate().stream()
                .collect(Collectors.toMap(SignInConfig::getDayNumber, Function.identity()));
        var days = configs.stream().map(GrowthRuleDTO.SignIn::dayNumber).collect(Collectors.toSet());
        signInConfigs.deleteAll(existing.values().stream().filter(config -> !days.contains(config.getDayNumber())).toList());
        signInConfigs.flush();
        // The cycle day identifies a reward slot; request IDs cannot redirect updates to another slot.
        for (GrowthRuleDTO.SignIn rule : configs) {
            SignInConfig entity = existing.getOrDefault(rule.dayNumber(), new SignInConfig());
            entity.setDayNumber(rule.dayNumber());
            entity.setRewardPoints(rule.rewardPoints());
            entity.setRewardExp(rule.rewardExp());
            entity.setExtraReward(rule.extraReward());
            entity.setIsCycleEnd(rule.isCycleEnd());
            signInConfigs.save(entity);
        }
        signInConfigs.flush();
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

}
