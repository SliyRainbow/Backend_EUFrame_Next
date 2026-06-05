package com.eypasoft.euframe.user.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.dto.UserGrowthDTO;
import com.eypasoft.euframe.user.entity.*;
import com.eypasoft.euframe.user.repository.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 用户成长中心 + 签到业务服务。
 *
 * 设计取舍：
 * - 签到日历以 {@link UserSignInRecord} 为一等数据：每签到一次写一行，按 (user_id, sign_in_date)
 *   唯一索引保证幂等。配合 {@link UserSignIn}（仅维护连续天数 + 最后签到日）共同支撑日历视图。
 * - 当时实际发放的奖励作为快照写到 {@link UserSignInRecord}，与 {@link SignInConfig}（管理员可改）
 *   解耦，避免管理员调整奖励配额后历史签到记录被改写。
 */
@Slf4j
@Service
public class UserGrowthService {

    @Autowired private UserRepository userRepository;
    @Autowired private UserTransactionRepository transactionRepository;
    @Autowired private LevelRuleRepository levelRuleRepository;
    @Autowired private TaskRuleRepository taskRuleRepository;
    @Autowired private SignInConfigRepository signInConfigRepository;
    @Autowired private UserSignInRepository userSignInRepository;
    @Autowired private UserSignInRecordRepository userSignInRecordRepository;
    @Autowired private UserExpLogRepository expLogRepository;

    /**
     * Self injection：拿到自己的 Spring 代理实例。
     * 用于在 distributeRewards 失败重试时跨方法触发 @Transactional(REQUIRES_NEW) ——
     * Java 直接调 this.doXxx() 会跳过代理，等同于普通方法调用。
     */
    @Autowired @org.springframework.context.annotation.Lazy
    private UserGrowthService self;

    private static final LocalDateTime FAR_PAST = LocalDateTime.of(2000, 1, 1, 0, 0);
    private static final int DEFAULT_REWARD_POINTS = 5;
    private static final int DEFAULT_REWARD_EXP = 5;

    // ========== 成长中心聚合（保留原逻辑，仅清理） ==========

    public UserGrowthDTO.UserGrowthStatsVO getUserGrowthStats(Long userId) {
        User user = userRepository.findById(userId).orElse(new User());
        int currentLevel = user.getLevel() != null ? user.getLevel() : 1;
        int currentExp = user.getExperience() != null ? user.getExperience() : 0;

        List<LevelRule> rules = levelRuleRepository.findAllByOrderByLevelAsc();
        int nextLevelExp = rules.stream()
                .filter(r -> r.getLevel() > currentLevel)
                .findFirst()
                .map(LevelRule::getMinExp)
                .orElse(currentExp);

        List<TaskRule> allTasks = taskRuleRepository.findAll();
        List<UserGrowthDTO.TaskProgressVO> dailyTasks = new ArrayList<>();
        List<UserGrowthDTO.TaskProgressVO> onceTasks = new ArrayList<>();
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();

        for (TaskRule task : allTasks) {
            if (!Boolean.TRUE.equals(task.getIsActive())) continue;
            boolean isOnce = "ONCE".equalsIgnoreCase(task.getType());
            LocalDateTime since = isOnce ? FAR_PAST : todayStart;
            long doneCount = expLogRepository.countByUserIdAndTaskCodeAndCreatedAtAfter(userId, task.getTaskCode(), since);
            boolean isFinished = task.getDailyLimit() > 0 && doneCount >= task.getDailyLimit();

            UserGrowthDTO.TaskProgressVO vo = UserGrowthDTO.TaskProgressVO.builder()
                    .name(task.getName())
                    .description(task.getDescription())
                    .rewardExp(task.getExpReward())
                    .rewardPoints(task.getPointsReward())
                    .doneCount((int) doneCount)
                    .totalCount(task.getDailyLimit())
                    .isFinished(isFinished)
                    .build();

            if (isOnce) onceTasks.add(vo);
            else dailyTasks.add(vo);
        }

        List<UserExpLog> logs = expLogRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 20));
        List<UserGrowthDTO.ExpLogVO> logVOs = logs.stream().map(log -> UserGrowthDTO.ExpLogVO.builder()
                .description(log.getDescription())
                .changeExp(log.getChangeExp())
                .createTime(log.getCreatedAt().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                .build()).collect(Collectors.toList());

        List<UserGrowthDTO.LevelRuleVO> ruleVOs = rules.stream().map(r -> UserGrowthDTO.LevelRuleVO.builder()
                .level(r.getLevel())
                .minExp(r.getMinExp())
                .build()).collect(Collectors.toList());

        return UserGrowthDTO.UserGrowthStatsVO.builder()
                .currentLevel(currentLevel)
                .currentExp(currentExp)
                .nextLevelExp(nextLevelExp)
                .expToNextLevel(Math.max(0, nextLevelExp - currentExp))
                .dailyTasks(dailyTasks)
                .onceTasks(onceTasks)
                .recentLogs(logVOs)
                .levelRules(ruleVOs)
                .build();
    }

    // ========== 签到 ==========

    /**
     * 拉取签到日历视图：指定月份的所有已签到日 + 当前连续天数 + 下一次奖励预览 + 循环奖励配置。
     */
    public UserGrowthDTO.SignInCalendarVO getSignInCalendar(Long userId, Integer year, Integer month) {
        YearMonth target = (year != null && month != null) ? YearMonth.of(year, month) : YearMonth.now();
        LocalDate today = LocalDate.now();
        LocalDate from = target.atDay(1);
        LocalDate to = target.atEndOfMonth();

        List<Integer> signedDays = userSignInRecordRepository
                .findByUserIdAndSignInDateBetween(userId, from, to).stream()
                .map(r -> r.getSignInDate().getDayOfMonth())
                .sorted()
                .collect(Collectors.toList());

        UserSignIn signState = userSignInRepository.findByUserId(userId).orElse(new UserSignIn());
        int continueDays = signState.getContinueDays() == null ? 0 : signState.getContinueDays();
        boolean signedToday = today.equals(signState.getLastSignInDate());

        List<SignInConfig> configs = signInConfigRepository.findAllByOrderByDayNumberAsc();
        Map<Integer, SignInConfig> configByDay = configs.stream()
                .collect(Collectors.toMap(SignInConfig::getDayNumber, c -> c, (a, b) -> a, HashMap::new));

        List<UserGrowthDTO.CycleRewardVO> cycleRewards = configs.stream()
                .map(c -> UserGrowthDTO.CycleRewardVO.builder()
                        .dayNumber(c.getDayNumber())
                        .rewardPoints(nullToZero(c.getRewardPoints()))
                        .rewardExp(nullToZero(c.getRewardExp()))
                        .isCycleEnd(Boolean.TRUE.equals(c.getIsCycleEnd()))
                        .build())
                .collect(Collectors.toList());

        int nextCycleDay = computeNextCycleDay(continueDays, signedToday, configs);
        SignInConfig nextConfig = configByDay.get(nextCycleDay);
        int nextRewardPoints = nextConfig != null ? nullToZero(nextConfig.getRewardPoints()) : DEFAULT_REWARD_POINTS;
        int nextRewardExp = nextConfig != null ? nullToZero(nextConfig.getRewardExp()) : DEFAULT_REWARD_EXP;

        return UserGrowthDTO.SignInCalendarVO.builder()
                .year(target.getYear())
                .month(target.getMonthValue())
                .daysInMonth(target.lengthOfMonth())
                .firstDayOfWeekMonday(toMondayBasedIndex(from.getDayOfWeek()))
                .firstDayOfWeekSunday(toSundayBasedIndex(from.getDayOfWeek()))
                .todayDay(YearMonth.from(today).equals(target) ? today.getDayOfMonth() : 0)
                .signedDays(signedDays)
                .signedToday(signedToday)
                .continueDays(continueDays)
                .nextCycleDay(nextCycleDay)
                .nextRewardPoints(nextRewardPoints)
                .nextRewardExp(nextRewardExp)
                .cycleRewards(cycleRewards)
                .build();
    }

    /**
     * 执行签到：维护连续天数、写入流水、按 SignInConfig 派发奖励快照。
     */
    @Transactional
    public UserGrowthDTO.SignInResultVO performSignIn(Long userId) {
        LocalDate today = LocalDate.now();

        UserSignIn signState = userSignInRepository.findByUserId(userId).orElse(new UserSignIn());
        if (signState.getUserId() == null) {
            signState.setUserId(userId);
            signState.setContinueDays(0);
        }

        if (today.equals(signState.getLastSignInDate())
                || userSignInRecordRepository.existsByUserIdAndSignInDate(userId, today)) {
            throw new BusinessException("今日已签到");
        }

        int previousContinue = signState.getContinueDays() == null ? 0 : signState.getContinueDays();
        int newContinue = today.minusDays(1).equals(signState.getLastSignInDate()) ? previousContinue + 1 : 1;
        signState.setContinueDays(newContinue);
        signState.setLastSignInDate(today);

        List<SignInConfig> configs = signInConfigRepository.findAllByOrderByDayNumberAsc();
        int rewardPoints = DEFAULT_REWARD_POINTS;
        int rewardExp = DEFAULT_REWARD_EXP;
        int cycleDay = 0;

        if (!configs.isEmpty()) {
            int maxConfigDay = configs.get(configs.size() - 1).getDayNumber();
            cycleDay = (newContinue - 1) % maxConfigDay + 1;
            int finalCycleDay = cycleDay;
            SignInConfig config = configs.stream()
                    .filter(c -> c.getDayNumber() == finalCycleDay)
                    .findFirst().orElse(null);
            if (config != null) {
                rewardPoints = nullToZero(config.getRewardPoints());
                rewardExp = nullToZero(config.getRewardExp());
            }
        }

        distributeRewards(userId, rewardPoints, rewardExp, "SIGN_IN", "每日签到");
        userSignInRepository.save(signState);

        UserSignInRecord record = new UserSignInRecord();
        record.setUserId(userId);
        record.setSignInDate(today);
        record.setCycleDay(cycleDay);
        record.setContinueDays(newContinue);
        record.setRewardPoints(rewardPoints);
        record.setRewardExp(rewardExp);
        userSignInRecordRepository.save(record);

        return UserGrowthDTO.SignInResultVO.builder()
                .signInDate(today.toString())
                .cycleDay(cycleDay)
                .rewardPoints(rewardPoints)
                .rewardExp(rewardExp)
                .continueDays(newContinue)
                .build();
    }

    // ========== 任务执行 ==========

    @Transactional
    public void executeTask(Long userId, String taskCode) {
        TaskRule task = taskRuleRepository.findByTaskCode(taskCode);
        if (task == null || !Boolean.TRUE.equals(task.getIsActive())) return;

        if (task.getDailyLimit() > 0) {
            LocalDateTime checkTime = "ONCE".equalsIgnoreCase(task.getType())
                    ? FAR_PAST
                    : LocalDate.now().atStartOfDay();
            long count = expLogRepository.countByUserIdAndTaskCodeAndCreatedAtAfter(userId, taskCode, checkTime);
            if (count >= task.getDailyLimit()) return;
        }

        distributeRewards(userId, task.getPointsReward(), task.getExpReward(), taskCode, task.getName());
    }

    // ========== 奖励派发与升级 ==========

    /**
     * 派发任务奖励。
     *
     * 并发安全：User 实体已加 @Version 乐观锁，并发的 distributeRewards 会有一方拿到
     * ObjectOptimisticLockingFailureException。这里用 REQUIRES_NEW + 短循环重试包一层：
     *   - REQUIRES_NEW 让每次重试都跑在独立事务里，避免外层事务被标记为 rollback-only 后重试也失败
     *   - 最多重试 3 次，3 次都失败说明持续高并发，记录日志放弃即可（任务奖励不是关键路径）
     *
     * 重试通过 self（@Autowired 自身的代理）调用 doDistributeRewards 实现 —— 内部直接 this.doXxx()
     * 会绕开 Spring 代理，@Transactional(REQUIRES_NEW) 不生效。这是 Spring AOP 的经典坑。
     *
     * 参考 #1 / #20 的安全债清单。
     */
    private void distributeRewards(Long userId, Integer points, Integer exp, String code, String desc) {
        int attempts = 0;
        while (true) {
            try {
                self.doDistributeRewards(userId, points, exp, code, desc);
                return;
            } catch (org.springframework.dao.OptimisticLockingFailureException e) {
                // OptimisticLockingFailureException 是父类，ObjectOptimisticLockingFailureException
                // 是 JPA 抛出的子类，单 catch 父类即可覆盖两者；multi-catch 列同继承链是编译错误。
                attempts++;
                if (attempts >= 3) {
                    log.warn("distributeRewards giving up after {} retries: userId={} code={} reason={}",
                            attempts, userId, code, e.getMessage());
                    return;
                }
            }
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void doDistributeRewards(Long userId, Integer points, Integer exp, String code, String desc) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) return;

        UserExpLog log = new UserExpLog();
        log.setUserId(userId);
        log.setTaskCode(code);
        log.setChangeExp(exp == null ? 0 : exp);
        log.setDescription(desc);
        expLogRepository.save(log);

        if (exp != null && exp > 0) {
            user.setExperience(nullToZero(user.getExperience()) + exp);
            checkLevelUp(user);
        }

        if (points != null && points > 0) {
            user.setPoints(nullToZero(user.getPoints()) + points);

            UserTransaction tx = new UserTransaction();
            tx.setUserId(userId);
            tx.setType("POINTS");
            tx.setAmount(BigDecimal.valueOf(points));
            tx.setDescription(desc);
            transactionRepository.save(tx);
        }

        userRepository.save(user);
    }

    public void checkLevelUp(User user) {
        List<LevelRule> rules = levelRuleRepository.findAllByOrderByMinExpDesc();
        for (LevelRule rule : rules) {
            if (nullToZero(user.getExperience()) >= rule.getMinExp()) {
                if (nullToZero(user.getLevel()) < rule.getLevel()) {
                    log.info("用户升级: ID={} -> Lv{}", user.getId(), rule.getLevel());
                    user.setLevel(rule.getLevel());
                }
                break;
            }
        }
    }

    @Transactional
    public void adminAdjust(Long userId, Integer points, Integer exp, String reason) {
        distributeRewards(userId, points, exp, "ADMIN_ADJUST", reason);
    }

    public List<LevelRule> getLevelRules() {
        return levelRuleRepository.findAllByOrderByLevelAsc();
    }

    // ========== 工具方法 ==========

    private static int nullToZero(Integer v) {
        return v == null ? 0 : v;
    }

    private static int computeNextCycleDay(int continueDays, boolean signedToday, List<SignInConfig> configs) {
        if (configs.isEmpty()) return 0;
        int maxConfigDay = configs.get(configs.size() - 1).getDayNumber();
        // 已签：下一次会再 +1；未签：今天签到时 continueDays+1
        int nextContinue = signedToday ? continueDays + 1 : continueDays + 1;
        return (nextContinue - 1) % maxConfigDay + 1;
    }

    /** 周一=1, 周二=2, ..., 周日=7 */
    private static int toMondayBasedIndex(DayOfWeek dow) {
        return dow.getValue();
    }

    /** 周日=1, 周一=2, ..., 周六=7 */
    private static int toSundayBasedIndex(DayOfWeek dow) {
        return dow.getValue() % 7 + 1;
    }
}
