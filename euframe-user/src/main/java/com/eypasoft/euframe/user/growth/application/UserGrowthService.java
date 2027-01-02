package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.growth.domain.GrowthAccount;
import com.eypasoft.euframe.user.growth.domain.GrowthMovement;
import com.eypasoft.euframe.user.growth.domain.LevelLadder;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort.Account;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort.SignInState;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthAccountPersistencePort.SignInFact;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRulePersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort.Reward;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort.ExperienceChange;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort.TaskCompletionSummary;
import com.eypasoft.euframe.user.growth.application.query.GrowthAccountSnapshot;
import com.eypasoft.euframe.user.growth.application.query.GrowthViews;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class UserGrowthService implements UserGrowthUseCase {
    public static final int DEFAULT_EXP_LOG_RETENTION_DAYS = 30;
    private static final Instant FAR_PAST = Instant.parse("2000-01-01T00:00:00Z");
    private static final int DEFAULT_REWARD_POINTS = 5;
    private static final int DEFAULT_REWARD_EXP = 5;

    private final GrowthAccountPersistencePort accounts;
    private final UserWalletService wallets;
    private final GrowthRulePersistencePort rules;
    private final GrowthRewardPersistencePort rewards;
    private final BusinessTimeProvider time;
    private final Duration experienceLogRetention;

    public UserGrowthService(GrowthAccountPersistencePort accounts, UserWalletService wallets,
                             GrowthRulePersistencePort rules, GrowthRewardPersistencePort rewards, BusinessTimeProvider time) {
        this(accounts, wallets, rules, rewards, time, DEFAULT_EXP_LOG_RETENTION_DAYS);
    }

    @Autowired
    public UserGrowthService(
            GrowthAccountPersistencePort accounts,
            UserWalletService wallets,
            GrowthRulePersistencePort rules,
            GrowthRewardPersistencePort rewards,
            BusinessTimeProvider time,
            @Value("${app.growth.experience-log-retention-days:30}") int retentionDays
    ) {
        if (retentionDays < 1) {
            throw new IllegalArgumentException("app.growth.experience-log-retention-days 必须为正数");
        }
        this.accounts = accounts;
        this.wallets = wallets;
        this.rules = rules;
        this.rewards = rewards;
        this.time = time;
        this.experienceLogRetention = Duration.ofDays(retentionDays);
    }

    @Override
    @Transactional
    public void initializeAccount(Long userId) {
        if (accounts.exists(userId)) return;
        accounts.save(Account.empty(userId));
        rewards.appendExperience(new ExperienceChange(userId, null, 0, 0,
                "ACCOUNT_OPENING", "ACCOUNT_OPENING", null, "成长账户开户"));
    }

    @Override
    @Transactional(readOnly = true)
    public GrowthViews.UserGrowthStatsVO getUserGrowthStats(Long userId) {
        Account account = requireGrowth(userId);
        int currentLevel = account.level();
        long currentExp = account.experience();

        List<GrowthRuleDTO.Level> levelRules = rules.levels();
        long nextLevelExp = levelRules.stream()
                .filter(rule -> rule.level() > currentLevel)
                .findFirst()
                .map(rule -> rule.minExp().longValue())
                .orElse(currentExp);

        List<GrowthRuleDTO.Task> activeTasks = rules.tasks().stream()
                .filter(task -> Boolean.TRUE.equals(task.isActive()))
                .toList();
        List<String> activeTaskCodes = activeTasks.stream()
                .map(GrowthRuleDTO.Task::taskCode)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        // Daily and lifetime task progress use one conditional-aggregation query scoped to active task codes.
        Instant startOfToday = time.startOfDay(time.today());
        Map<String, TaskCompletionSummary> completionSummaries = activeTaskCodes.isEmpty()
                ? Map.of()
                : rewards.taskCompletionSummaries(userId, activeTaskCodes, startOfToday);

        List<GrowthViews.TaskProgressVO> dailyTasks = new ArrayList<>();
        List<GrowthViews.TaskProgressVO> onceTasks = new ArrayList<>();
        for (GrowthRuleDTO.Task task : activeTasks) {
            boolean once = "ONCE".equalsIgnoreCase(task.type());
            TaskCompletionSummary summary = task.taskCode() == null ? null : completionSummaries.get(task.taskCode());
            long done = summary == null ? 0L : (once ? summary.totalDone() : summary.todayDone());
            boolean finished = task.dailyLimit() > 0 && done >= task.dailyLimit();
            GrowthViews.TaskProgressVO view = GrowthViews.TaskProgressVO.builder()
                    .name(task.name())
                    .description(task.description())
                    .rewardExp(nullToZero(task.expReward()))
                    .rewardPoints(nullToZero(task.pointsReward()))
                    .doneCount(Math.toIntExact(Math.min(done, Integer.MAX_VALUE)))
                    .totalCount(nullToZero(task.dailyLimit()))
                    .isFinished(finished)
                    .build();
            (once ? onceTasks : dailyTasks).add(view);
        }

        // 经验记录通过 /api/v1/growth/experience-logs 按需分页读取（限定近 30 天），首屏聚合不再白查流水表。
        List<GrowthViews.ExpLogVO> recentLogs = List.of();

        List<GrowthViews.LevelRuleVO> ruleViews = levelRules.stream()
                .map(rule -> GrowthViews.LevelRuleVO.builder()
                        .level(rule.level())
                        .minExp(rule.minExp())
                        .build())
                .toList();

        return GrowthViews.UserGrowthStatsVO.builder()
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

    @Override
    @Transactional(readOnly = true)
    public PageResult<GrowthViews.ExpLogVO> getExperienceLogs(Long userId, PageWindow page) {
        requireGrowth(userId);
        page.offset();
        Instant since = time.now().minus(experienceLogRetention);
        return rewards.experienceLogs(userId, since, page)
                .map(entry -> GrowthViews.ExpLogVO.builder()
                        .description(entry.description())
                        .changeExp(entry.amount())
                        .createTime(time.formatMinute(entry.createdAt()))
                        .build());
    }

    @Override
    @Transactional(readOnly = true)
    public GrowthViews.SignInCalendarVO getSignInCalendar(Long userId, Integer year, Integer month) {
        LocalDate today = time.today();
        if (year != null && month != null && (year < 1 || year > 9999 || month < 1 || month > 12)) {
            throw new BusinessException(400, "api.invalid_request", "签到日历年月无效");
        }
        YearMonth target = year != null && month != null ? YearMonth.of(year, month) : YearMonth.from(today);
        LocalDate from = target.atDay(1);
        LocalDate to = target.atEndOfMonth();

        List<Integer> signedDays = accounts.signedDates(userId, from, to)
                .stream().map(LocalDate::getDayOfMonth).sorted().toList();
        SignInState state = accounts.signInState(userId).orElse(SignInState.empty(userId));
        int consecutiveDays = nullToZero(state.continueDays());
        boolean signedToday = today.equals(state.lastSignInDate());
        List<GrowthRuleDTO.SignIn> configs = rules.signInConfigs();
        Map<Integer, GrowthRuleDTO.SignIn> configByDay = configs.stream().collect(Collectors.toMap(
                GrowthRuleDTO.SignIn::dayNumber, value -> value, (first, ignored) -> first, HashMap::new));
        int nextCycleDay = computeNextCycleDay(consecutiveDays, state.lastSignInDate(), today, configs);
        GrowthRuleDTO.SignIn next = configByDay.get(nextCycleDay);

        return GrowthViews.SignInCalendarVO.builder()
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
                .nextRewardPoints(next == null ? DEFAULT_REWARD_POINTS : nullToZero(next.rewardPoints()))
                .nextRewardExp(next == null ? DEFAULT_REWARD_EXP : nullToZero(next.rewardExp()))
                .cycleRewards(configs.stream().map(config -> GrowthViews.CycleRewardVO.builder()
                        .dayNumber(config.dayNumber())
                        .rewardPoints(nullToZero(config.rewardPoints()))
                        .rewardExp(nullToZero(config.rewardExp()))
                        .isCycleEnd(Boolean.TRUE.equals(config.isCycleEnd()))
                        .build()).toList())
                .build();
    }

    @Override
    @Transactional
    public GrowthViews.SignInResultVO performSignIn(Long userId) {
        LocalDate today = time.today();
        Account growth = requireGrowthForUpdate(userId);
        SignInState state = accounts.signInState(userId).orElse(SignInState.empty(userId));
        if (today.equals(state.lastSignInDate()) || accounts.signedOn(userId, today)) {
            throw new BusinessException("今日已签到");
        }

        int previous = nullToZero(state.continueDays());
        int consecutive = today.minusDays(1).equals(state.lastSignInDate()) ? previous + 1 : 1;
        state = new SignInState(state.id(), userId, consecutive, today);

        List<GrowthRuleDTO.SignIn> configs = rules.signInConfigs();
        int cycleDay = configs.isEmpty() ? 0 : (consecutive - 1) % configs.getLast().dayNumber() + 1;
        GrowthRuleDTO.SignIn config = configs.stream().filter(value -> value.dayNumber() == cycleDay).findFirst().orElse(null);
        int rewardPoints = config == null ? DEFAULT_REWARD_POINTS : nullToZero(config.rewardPoints());
        int rewardExp = config == null ? DEFAULT_REWARD_EXP : nullToZero(config.rewardExp());

        accounts.recordSignIn(new SignInFact(userId, today, cycleDay, consecutive, rewardPoints, rewardExp));
        accounts.saveSignInState(state);

        distributeRewards(growth, rewardPoints, rewardExp, "SIGN_IN", "SIGN_IN:" + today,
                "SIGN_IN", null, "每日签到");
        return GrowthViews.SignInResultVO.builder()
                .signInDate(today.toString())
                .cycleDay(cycleDay)
                .rewardPoints(rewardPoints)
                .rewardExp(rewardExp)
                .continueDays(consecutive)
                .build();
    }

    @Override
    @Transactional
    public void executeTask(Long userId, String taskCode) {
        GrowthRuleDTO.Task task = rules.task(taskCode).orElse(null);
        if (task == null || !Boolean.TRUE.equals(task.isActive())) return;
        Account growth = requireGrowthForUpdate(userId);
        boolean once = "ONCE".equalsIgnoreCase(task.type());
        LocalDate today = time.today();
        Instant since = once ? FAR_PAST : time.startOfDay(today);
        long completed = rewards.completedTaskCount(userId, taskCode, since);
        if (task.dailyLimit() > 0 && completed >= task.dailyLimit()) return;

        String period = once ? "ONCE" : today.toString();
        String businessKey = "TASK:" + taskCode + ":" + period + ":" + (completed + 1);
        distributeRewards(growth, nullToZero(task.pointsReward()), nullToZero(task.expReward()),
                "TASK_REWARD", businessKey, taskCode, null, task.name());
    }

    @Override
    @Transactional
    public void adminAdjust(Long userId, Integer points, Integer exp, String reason,
                            String idempotencyKey, Long operatorUserId) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new BusinessException(400, "api.invalid_request", "缺少有效的幂等键");
        }
        Account growth = requireGrowthForUpdate(userId);
        String businessKey = "ADMIN_GROWTH:" + idempotencyKey;
        distributeRewards(growth, nullToZero(points), nullToZero(exp), "ADMIN_ADJUST",
                businessKey, "ADMIN_ADJUST", operatorUserId,
                reason == null || reason.isBlank() ? "管理员人工调整" : reason);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrowthRuleDTO.Level> getLevelRules() { return rules.levels(); }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, GrowthAccountSnapshot> getAccountSnapshots(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        return accounts.findAll(userIds).stream().collect(Collectors.toUnmodifiableMap(
                Account::userId,
                account -> new GrowthAccountSnapshot(account.level(), account.experience())
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public GrowthAccountSnapshot getAccountSnapshot(Long userId) {
        return accounts.find(userId)
                .map(account -> new GrowthAccountSnapshot(account.level(), account.experience()))
                .orElse(GrowthAccountSnapshot.empty());
    }

    private boolean distributeRewards(Account growth, long points, long exp,
                                      String businessType, String businessKey, String taskCode,
                                      Long operatorUserId, String description) {
        Long userId = growth.userId();
        Reward requested = new Reward(userId, businessType, businessKey, taskCode, exp, points, operatorUserId, description);
        var previous = rewards.find(userId, businessKey);
        if (previous.isPresent()) {
            if (!previous.get().equals(requested)) {
                throw new BusinessException(409, "api.conflict", "幂等键已用于不同的成长调整");
            }
            return false;
        }
        rewards.record(requested);

        if (exp != 0) {
            // 等级由聚合按经验推导，不允许调用方单独设置——这是经验/等级不漂移的唯一保证。
            // 阶梯在本次调用内加载一次并复用，避免「重建聚合」和「增减经验」各查一次全表。
            LevelLadder ladder = loadLevelLadder();
            GrowthMovement movement = GrowthAccount.of(growth.experience(), ladder).gain(exp, ladder);
            rewards.appendExperience(new ExperienceChange(userId, taskCode, exp, movement.after(),
                    businessType, businessKey, operatorUserId, description));
            accounts.save(new Account(userId, movement.result().level(), movement.after(), growth.version()));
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
    private LevelLadder loadLevelLadder() { return new LevelLadder(rules.levelThresholds()); }

    private Account requireGrowth(Long userId) {
        return accounts.find(userId).orElseThrow(() -> new BusinessException("用户成长账户不存在"));
    }

    private Account requireGrowthForUpdate(Long userId) {
        if (userId == null || userId <= 0) throw new BusinessException("用户不存在");
        return accounts.lock(userId)
                .orElseThrow(() -> new BusinessException("用户成长账户不存在"));
    }

    private static int computeNextCycleDay(int consecutiveDays, LocalDate lastSignInDate, LocalDate today,
                                          List<GrowthRuleDTO.SignIn> configs) {
        if (configs.isEmpty()) return 0;
        int max = configs.getLast().dayNumber();
        boolean continuous = today.equals(lastSignInDate) || today.minusDays(1).equals(lastSignInDate);
        int base = continuous ? consecutiveDays + 1 : 1;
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

}
