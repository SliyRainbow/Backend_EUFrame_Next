package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.user.entity.*;
import com.eypasoft.euframe.user.repository.*;
import com.eypasoft.euframe.user.service.UserGrowthService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AdminGrowthService {

    @Autowired private LevelRuleRepository levelRuleRepository;
    @Autowired private TaskRuleRepository taskRuleRepository;
    @Autowired private SignInConfigRepository signInConfigRepository;

    @Autowired private UserGrowthService userGrowthService;

    // === 等级规则管理 ===
    public List<LevelRule> getAllLevels() {
        return levelRuleRepository.findAllByOrderByLevelAsc();
    }

    public void saveLevel(LevelRule rule) {
        levelRuleRepository.save(rule);
    }

    public void deleteLevel(Long id) {
        levelRuleRepository.deleteById(id);
    }

    // === 任务规则管理 ===
    public List<TaskRule> getAllTasks() {
        return taskRuleRepository.findAll();
    }

    public void saveTask(TaskRule rule) {
        taskRuleRepository.save(rule);
    }

    public void deleteTask(Long id) {
        taskRuleRepository.deleteById(id);
    }

    // === 签到配置管理 ===
    public List<SignInConfig> getSignInConfigs() {
        return signInConfigRepository.findAllByOrderByDayNumberAsc();
    }

    @Transactional
    public void updateSignInConfigs(List<SignInConfig> configs) {
        // 简单策略：全量覆盖。因为签到配置也就7条数据。
        signInConfigRepository.deleteAll();
        signInConfigRepository.saveAll(configs);
    }

    // === 用户人工干预 ===
    public void adjustUser(Long userId, Integer amount, String type, String reason) {
        if ("POINTS".equalsIgnoreCase(type)) {
            userGrowthService.adminAdjust(userId, amount, 0, reason);
        } else if ("EXPERIENCE".equalsIgnoreCase(type)) {
            userGrowthService.adminAdjust(userId, 0, amount, reason);
        }
    }
}