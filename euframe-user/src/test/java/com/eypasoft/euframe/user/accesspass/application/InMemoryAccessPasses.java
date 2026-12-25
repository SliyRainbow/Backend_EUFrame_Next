package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.user.accesspass.application.port.out.AccessPassPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPlanPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchasePersistencePort;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 内容通行证四个出站端口的内存实现，共享同一份数据。
 * 不模拟事务与锁：并发与回滚由真实库上的集成测试覆盖；这里只记下谁拿过锁。
 */
final class InMemoryAccessPasses
        implements AccessPassPersistencePort, PassPlanPersistencePort, PassPurchasePersistencePort, AccountBirthdayPort {

    private final Map<Long, AccessPass> current = new HashMap<>();
    private final List<AccessPass> revoked = new ArrayList<>();
    private final Map<Long, PassPlan> plans = new LinkedHashMap<>();
    private final List<PassPurchase> purchases = new ArrayList<>();
    private final Map<Long, LocalDate> birthdays = new HashMap<>();
    private final List<Long> locks = new ArrayList<>();
    private long nextPassId = 100;
    private long nextPlanId = 1;
    private long nextPurchaseId = 1;

    // ---- 通行证

    @Override
    public void lock(long userId) {
        locks.add(userId);
    }

    @Override
    public Optional<AccessPass> findCurrent(long userId) {
        return Optional.ofNullable(current.get(userId));
    }

    @Override
    public AccessPass save(AccessPass pass) {
        AccessPass existing = current.get(pass.userId());
        if (pass.id() == AccessPass.UNSAVED_ID && existing != null) {
            throw new IllegalStateException("uk_content_access_pass_active: a second unrevoked pass");
        }
        AccessPass saved = pass.id() == AccessPass.UNSAVED_ID
                ? new AccessPass(nextPassId++, pass.userId(), pass.rating(), pass.method(), pass.grantedBy(),
                pass.grantedAt(), pass.expiresAt(), pass.note())
                : pass;
        current.put(saved.userId(), saved);
        return saved;
    }

    @Override
    public void revoke(long passId, long operatorId, Instant now) {
        AccessPass pass = current.values().stream().filter(candidate -> candidate.id() == passId).findFirst()
                .orElseThrow(() -> new IllegalStateException("pass " + passId + " vanished"));
        current.remove(pass.userId());
        revoked.add(pass);
    }

    // ---- 套餐

    @Override
    public Optional<PassPlan> findById(long planId) {
        return Optional.ofNullable(plans.get(planId));
    }

    @Override
    public List<PassPlan> findListed() {
        return ordered().stream().filter(PassPlan::listed).toList();
    }

    @Override
    public List<PassPlan> findAll() {
        return ordered();
    }

    @Override
    public PassPlan save(PassPlan plan) {
        PassPlan saved = plan.id() == PassPlan.UNSAVED_ID ? plan.withId(nextPlanId++) : plan;
        plans.put(saved.id(), saved);
        return saved;
    }

    @Override
    public Map<Long, Long> countPurchases(Collection<Long> planIds) {
        Map<Long, Long> counts = new HashMap<>();
        purchases.stream().filter(purchase -> planIds.contains(purchase.planId()))
                .forEach(purchase -> counts.merge(purchase.planId(), 1L, Long::sum));
        return counts;
    }

    @Override
    public void delete(long planId) {
        plans.remove(planId);
    }

    // ---- 购买记录

    @Override
    public Optional<PassPurchase> findByIdempotencyKey(long userId, String idempotencyKey) {
        return purchases.stream()
                .filter(purchase -> purchase.userId() == userId && purchase.idempotencyKey().equals(idempotencyKey))
                .findFirst();
    }

    @Override
    public PassPurchase save(PassPurchase purchase) {
        PassPurchase saved = new PassPurchase(nextPurchaseId++, purchase.purchaseNo(), purchase.userId(), purchase.planId(),
                purchase.planName(), purchase.rating(), purchase.durationDays(), purchase.charge(), purchase.change(), purchase.expiresAt(),
                purchase.ageAttested(), purchase.idempotencyKey(), purchase.createdAt());
        purchases.add(saved);
        return saved;
    }

    // ---- 生日

    @Override
    public Optional<LocalDate> birthdayOf(long userId) {
        return Optional.ofNullable(birthdays.get(userId));
    }

    // ---- 布置与断言

    void bornOn(long userId, LocalDate birthday) {
        birthdays.put(userId, birthday);
    }

    List<PassPurchase> purchases() {
        return List.copyOf(purchases);
    }

    List<AccessPass> revoked() {
        return List.copyOf(revoked);
    }

    List<Long> locks() {
        return List.copyOf(locks);
    }

    private List<PassPlan> ordered() {
        return plans.values().stream()
                .sorted(Comparator.comparingInt(PassPlan::sortOrder).thenComparingLong(PassPlan::id))
                .toList();
    }
}
