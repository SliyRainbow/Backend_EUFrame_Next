package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.growth.domain.GrowthAccount;
import com.eypasoft.euframe.user.growth.domain.GrowthMovement;
import com.eypasoft.euframe.user.growth.domain.LevelLadder;
import com.eypasoft.euframe.user.growth.domain.LevelThreshold;
import com.eypasoft.euframe.user.growth.adapter.in.web.dto.UserGrowthDTO;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntry;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFact;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfig;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccount;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignIn;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecord;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntryRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFactRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccountRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecordRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class UserGrowthService implements com.eypasoft.euframe.user.api.GrowthTaskExecutor {
    private static final Instant FAR_PAST = Instant.parse("2000-01-01T00:00:00Z");
    private static final int DEFAULT_REWARD_POINTS = 5;
    private static final int DEFAULT_REWARD_EXP = 5;

    private final UserGrowthAccountRepository growthAccounts;
    private final UserWalletService wallets;
    private final LevelRuleRepository levelRules;
    private final TaskRuleRepository taskRules;
    private final SignInConfigRepository signInConfigs;
    private final UserSignInRepository signInStates;
    private final UserSignInRecordRepository signInRecords;
    private final ExperienceEntryRepository experienceEntries;
    private final RewardFactRepository rewardFacts;
    private final BusinessTimeProvider time;

    public UserGrowthService(
            UserGrowthAccountRepository growthAccounts,
            UserWalletService wallets,
            LevelRuleRepository levelRules,
            TaskRuleRepository taskRules,
            SignInConfigRepository signInConfigs,
            UserSignInRepository signInStates,
            UserSignInRecordRepository signInRecords,
            ExperienceEntryRepository experienceEntries,
            RewardFactRepository rewardFacts,
            BusinessTimeProvider time
    ) {
        this.growthAccounts = growthAccounts;
        this.wallets = wallets;
        this.levelRules = levelRules;
        this.taskRules = taskRules;
        this.signInConfigs = signInConfigs;
        this.signInStates = signInStates;
        this.signInRecords = signInRecords;
        this.experienceEntries = experienceEntries;
        this.rewardFacts = rewardFacts;
        this.time = time;
    }

    @Transactional
    public void initializeAccount(Long userId) {
        if (growthAccounts.existsById(userId)) return;
        growthAccounts.save(UserGrowthAccount.empty(userId));
        experienceEntries.save(ExperienceEntry.create(userId, null, 0, 0,
                "ACCOUNT_OPENING", "ACCOUNT_OPENING", null, "成长账户开户"));
    }

    @Transactional(readOnly = true)
    public UserGrowthDTO.UserGrowthStatsVO getUserGrowthStats(Long userId) {
        UserGrowthAccount account = requireGrowth(userId);
        int currentLevel = account.getLevel();
        long currentExp = account.getExperience();

        List<LevelRule> rules = levelRules.findAllByOrderByLevelAsc();
        long nextLevelExp = rules.stream()
                .filter(rule -> rule.getLevel() > currentLevel)
                .findFirst()
                .map(rule -> rule.getMinExp().longValue())
                .orElse(currentExp);

        // B15：完成度不再逐任务 COUNT（任务数 N = 查询数 N），改为两条分组查询——
        // 日任务统计当天零点起的完成数，一次性任务统计全历史；窗口外自然计 0。
        Instant startOfToday = time.startOfDay(time.today());
        Map<String, Long> doneToday = completionMap(rewardFacts.countByTaskSince(userId, startOfToday));
        Map<String, Long> doneEver = completionMap(rewardFacts.countByTaskSince(userId, FAR_PAST));

        List<UserGrowthDTO.TaskProgressVO> dailyTasks = new ArrayList<>();
        List<UserGrowthDTO.TaskProgressVO> onceTasks = new ArrayList<>();
        for (TaskRule task : taskRules.findAll()) {
            if (!Boolean.TRUE.equals(task.getIsActive())) continue;
            boolean once = "ONCE".equalsIgnoreCase(task.getType());
            long done = once
                    ? doneEver.getOrDefault(task.getTaskCode(), 0L)
                    : doneToday.getOrDefault(task.getTaskCode(), 0L);
            boolean finished = task.getDailyLimit() > 0 && done >= task.getDailyLimit();
            UserGrowthDTO.TaskProgressVO view = UserGrowthDTO.TaskProgressVO.builder()
                    .name(task.getName())
                    .description(task.getDescription())
                    .rewardExp(nullToZero(task.getExpReward()))
                    .rewardPoints(nullToZero(task.getPointsReward()))
                    .doneCount(Math.toIntExact(Math.min(done, Integer.MAX_VALUE)))
                    .totalCount(nullToZero(task.getDailyLimit()))
                    .isFinished(finished)
                    .build();
            (once ? onceTasks : dailyTasks).add(view);
        }

        List<UserGrowthDTO.ExpLogVO> recentLogs = experienceEntries
                .findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 20))
                .stream()
                .map(entry -> UserGrowthDTO.ExpLogVO.builder()
                        .description(entry.getDescription())
                        .changeExp(entry.getAmount())
                        .createTime(time.formatMinute(entry.getCreatedAt()))
                        .build())
                .toList();

        List<UserGrowthDTO.LevelRuleVO> ruleViews = rules.stream()
                .map(rule -> UserGrowthDTO.LevelRuleVO.builder()
                        .level(rule.getLevel())
                        .minExp(rule.getMinExp())
                        .build())
                .toList();

        return UserGrowthDTO.UserGrowthStatsVO.builder()
                .currentLevel(currentLevel)
                .currentExp(currentExp)
                .nextLevelExp(nextLevelExp)
                .expToNextLevel(Math.max(0, nextLevelExp - currentExp))
                .dailyTasks(dailyTasks)
                .onceTasks(onceTasks)
                .recentLogs(recentLogs)
                .levelRules(ruleViews)
                .build();
    }

    @Transactional(readOnly = true)
    public UserGrowthDTO.SignInCalendarVO getSignInCalendar(Long userId, Integer year, Integer month) {
        LocalDate today = time.today();
        YearMonth target = year != null && month != null ? YearMonth.of(year, month) : YearMonth.from(today);
        LocalDate from = target.atDay(1);
        LocalDate to = target.atEndOfMonth();

        List<Integer> signedDays = signInRecords.findByUserIdAndSignInDateBetween(userId, from, to)
                .stream().map(record -> record.getSignInDate().getDayOfMonth()).sorted().toList();
        UserSignIn state = signInStates.findByUserId(userId).orElse(new UserSignIn());
        int consecutiveDays = nullToZero(state.getContinueDays());
        boolean signedToday = today.equals(state.getLastSignInDate());
        List<SignInConfig> configs = signInConfigs.findAllByOrderByDayNumberAsc();
        Map<Integer, SignInConfig> configByDay = configs.stream().collect(Collectors.toMap(
                SignInConfig::getDayNumber, value -> value, (first, ignored) -> first, HashMap::new));
        int nextCycleDay = computeNextCycleDay(consecutiveDays, signedToday, configs);
        SignInConfig next = configByDay.get(nextCycleDay);

        return UserGrowthDTO.SignInCalendarVO.builder()
                .year(target.getYear())
                .month(target.getMonthValue())
                .daysInMonth(target.lengthOfMonth())
                .firstDayOfWeekMonday(toMondayBasedIndex(from.getDayOfWeek()))
                .firstDayOfWeekSunday(toSundayBasedIndex(from.getDayOfWeek()))
                .todayDay(YearMonth.from(today).equals(target) ? today.getDayOfMonth() : 0)
                .signedDays(signedDays)
                .signedToday(signedToday)
                .continueDays(consecutiveDays)
                .nextCycleDay(nextCycleDay)
                .nextRewardPoints(next == null ? DEFAULT_REWARD_POINTS : nullToZero(next.getRewardPoints()))
                .nextRewardExp(next == null ? DEFAULT_REWARD_EXP : nullToZero(next.getRewardExp()))
                .cycleRewards(configs.stream().map(config -> UserGrowthDTO.CycleRewardVO.builder()
                        .dayNumber(config.getDayNumber())
                        .rewardPoints(nullToZero(config.getRewardPoints()))
                        .rewardExp(nullToZero(config.getRewardExp()))
                        .isCycleEnd(Boolean.TRUE.equals(config.getIsCycleEnd()))
                        .build()).toList())
                .build();
    }

    @Transactional
    public UserGrowthDTO.SignInResultVO performSignIn(Long userId) {
        LocalDate today = time.today();
        UserGrowthAccount growth = requireGrowthForUpdate(userId);
        UserSignIn state = signInStates.findByUserId(userId).orElse(new UserSignIn());
        if (state.getUserId() == null) {
            state.setUserId(userId);
            state.setContinueDays(0);
        }
        if (today.equals(state.getLastSignInDate()) || signInRecords.existsByUserIdAndSignInDate(userId, today)) {
            throw new BusinessException("今日已签到");
        }

        int previous = nullToZero(state.getContinueDays());
        int consecutive = today.minusDays(1).equals(state.getLastSignInDate()) ? previous + 1 : 1;
        state.setContinueDays(consecutive);
        state.setLastSignInDate(today);

        List<SignInConfig> configs = signInConfigs.findAllByOrderByDayNumberAsc();
        int cycleDay = configs.isEmpty() ? 0 : (consecutive - 1) % configs.get(configs.size() - 1).getDayNumber() + 1;
        SignInConfig config = configs.stream().filter(value -> value.getDayNumber() == cycleDay).findFirst().orElse(null);
        int rewardPoints = config == null ? DEFAULT_REWARD_POINTS : nullToZero(config.getRewardPoints());
        int rewardExp = config == null ? DEFAULT_REWARD_EXP : nullToZero(config.getRewardExp());

        UserSignInRecord record = new UserSignInRecord();
        record.setUserId(userId);
        record.setSignInDate(today);
        record.setCycleDay(cycleDay);
        record.setContinueDays(consecutive);
        record.setRewardPoints(rewardPoints);
        record.setRewardExp(rewardExp);
        signInRecords.saveAndFlush(record);
        signInStates.save(state);

        distributeRewards(growth, rewardPoints, rewardExp, "SIGN_IN", "SIGN_IN:" + today,
                "SIGN_IN", null, "每日签到");
        return UserGrowthDTO.SignInResultVO.builder()
                .signInDate(today.toString())
                .cycleDay(cycleDay)
                .rewardPoints(rewardPoints)
                .rewardExp(rewardExp)
                .continueDays(consecutive)
                .build();
    }

    @Transactional
    @Override
    public void executeTask(Long userId, String taskCode) {
        TaskRule task = taskRules.findByTaskCode(taskCode);
        if (task == null || !Boolean.TRUE.equals(task.getIsActive())) return;
        UserGrowthAccount growth = requireGrowthForUpdate(userId);
        boolean once = "ONCE".equalsIgnoreCase(task.getType());
        LocalDate today = time.today();
        Instant since = once ? FAR_PAST : time.startOfDay(today);
        long completed = rewardFacts.countByUserIdAndTaskCodeAndCreatedAtAfter(userId, taskCode, since);
        if (task.getDailyLimit() > 0 && completed >= task.getDailyLimit()) return;

        String period = once ? "ONCE" : today.toString();
        String businessKey = "TASK:" + taskCode + ":" + period + ":" + (completed + 1);
        distributeRewards(growth, nullToZero(task.getPointsReward()), nullToZero(task.getExpReward()),
                "TASK_REWARD", businessKey, taskCode, null, task.getName());
    }

    @Transactional
    public void adminAdjust(Long userId, Integer points, Integer exp, String reason,
                            String idempotencyKey, Long operatorUserId) {
        UserGrowthAccount growth = requireGrowthForUpdate(userId);
        String businessKey = "ADMIN_GROWTH:" + idempotencyKey;
        distributeRewards(growth, nullToZero(points), nullToZero(exp), "ADMIN_ADJUST",
                businessKey, "ADMIN_ADJUST", operatorUserId,
                reason == null || reason.isBlank() ? "管理员人工调整" : reason);
    }

    @Transactional(readOnly = true)
    public List<com.eypasoft.euframe.user.dto.GrowthRuleDTO.Level> getLevelRules() {
        return levelRules.findAllByOrderByLevelAsc().stream()
                .map(rule -> new com.eypasoft.euframe.user.dto.GrowthRuleDTO.Level(
                        rule.getId(), rule.getLevel(), rule.getMinExp(), rule.getName(),
                        rule.getIcon(), rule.getPrivileges()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, GrowthAccountSnapshot> getAccountSnapshots(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        return growthAccounts.findAllById(userIds).stream().collect(Collectors.toUnmodifiableMap(
                UserGrowthAccount::getUserId,
                account -> new GrowthAccountSnapshot(account.getLevel(), account.getExperience())
        ));
    }

    @Transactional(readOnly = true)
    public GrowthAccountSnapshot getAccountSnapshot(Long userId) {
        return growthAccounts.findById(userId)
                .map(account -> new GrowthAccountSnapshot(account.getLevel(), account.getExperience()))
                .orElse(GrowthAccountSnapshot.empty());
    }

    private boolean distributeRewards(UserGrowthAccount growth, long points, long exp,
                                      String businessType, String businessKey, String taskCode,
                                      Long operatorUserId, String description) {
        Long userId = growth.getUserId();
        if (rewardFacts.existsByUserIdAndBusinessKey(userId, businessKey)) return false;
        rewardFacts.saveAndFlush(RewardFact.create(userId, businessType, businessKey, taskCode,
                exp, points, operatorUserId, description));

        if (exp != 0) {
            // 等级由聚合按经验推导，不允许调用方单独设置——这是经验/等级不漂移的唯一保证。
            // 阶梯在本次调用内加载一次并复用，避免「重建聚合」和「增减经验」各查一次全表。
            LevelLadder ladder = loadLevelLadder();
            GrowthMovement movement = GrowthAccount.of(growth.getExperience(), ladder).gain(exp, ladder);
            growth.setExperience(movement.after());
            growth.setLevel(movement.result().level());
            experienceEntries.save(ExperienceEntry.create(userId, taskCode, exp, movement.after(),
                    businessType, businessKey, operatorUserId, description));
            growthAccounts.save(growth);
        }
        wallets.creditPoints(userId, points, businessType, businessKey, operatorUserId, description);
        return true;
    }

    /**
     * 加载当前等级阶梯。
     *
     * <p>刻意<b>不</b>缓存在字段上：本类是 Spring 单例，实例字段会跨请求跨线程共享，
     * 管理员改完等级规则后还会读到旧阈值。调用方在一次操作内复用返回值即可。</p>
     */
    private LevelLadder loadLevelLadder() {
        return new LevelLadder(levelRules.findAllByOrderByMinExpDesc().stream()
                .map(rule -> new LevelThreshold(rule.getLevel(), rule.getMinExp()))
                .toList());
    }

    private UserGrowthAccount requireGrowth(Long userId) {
        return growthAccounts.findById(userId).orElseThrow(() -> new BusinessException("用户成长账户不存在"));
    }

    private UserGrowthAccount requireGrowthForUpdate(Long userId) {
        if (userId == null || userId <= 0) throw new BusinessException("用户不存在");
        return growthAccounts.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException("用户成长账户不存在"));
    }

    public record GrowthAccountSnapshot(int level, long experience) {
        public static GrowthAccountSnapshot empty() {
            return new GrowthAccountSnapshot(1, 0L);
        }
    }

    private static int computeNextCycleDay(int consecutiveDays, boolean signedToday, List<SignInConfig> configs) {
        if (configs.isEmpty()) return 0;
        int max = configs.get(configs.size() - 1).getDayNumber();
        int base = signedToday ? consecutiveDays + 1 : Math.max(1, consecutiveDays + 1);
        return (base - 1) % max + 1;
    }

    private static int toMondayBasedIndex(DayOfWeek day) {
        return day.getValue();
    }

    private static int toSundayBasedIndex(DayOfWeek day) {
        return day == DayOfWeek.SUNDAY ? 1 : day.getValue() + 1;
    }

    private static int nullToZero(Integer value) {
        return value == null ? 0 : value;
    }

    /** 分组结果转 taskCode → 完成数；同码多行（理论不出现）取最大值保守处理。 */
    private static Map<String, Long> completionMap(List<RewardFactRepository.TaskCompletion> rows) {
        Map<String, Long> result = new HashMap<>();
        for (RewardFactRepository.TaskCompletion row : rows) {
            result.merge(row.getTaskCode(), row.getDone(), Math::max);
        }
        return result;
    }
}
