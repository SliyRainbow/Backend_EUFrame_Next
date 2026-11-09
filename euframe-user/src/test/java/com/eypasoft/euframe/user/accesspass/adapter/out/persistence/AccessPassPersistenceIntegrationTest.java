package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassMethod;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

/**
 * 通行证在真实 PostgreSQL 上的持久化语义：一人至多一条未撤销记录、撤销后可以再开、改原行；
 * 套餐按排序读、卖出次数按套餐数；购买记录同一个幂等键只一行、实付与成年声明的 CHECK；生日按主键读。
 */
class AccessPassPersistenceIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");
    private static final long BUYER = 9301L;
    private static final long OTHER = 9302L;

    private AccessPassPersistence persistence;
    private final List<Long> planIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        persistence = AccessPassPersistence.open(PostgresIntegrationDatabase.dataSource(), Clock.fixed(NOW, ZoneOffset.UTC));
        persistence.jdbc().update("DELETE FROM identity.content_access_pass_plan");
        persistence.createAccount(BUYER, LocalDate.of(2000, 1, 2));
        persistence.createAccount(OTHER, null);
    }

    @AfterEach
    void tearDown() {
        persistence.drop(List.of(BUYER, OTHER), planIds);
        persistence.close();
    }

    @Test
    void aPassIsOneUnrevokedRowPerPersonUpdatedInPlace() {
        AccessPass opened = persistence.passes().save(AccessPass.purchased(null, BUYER, PassRating.TEEN,
                NOW.plus(Duration.ofDays(30)), "购买", NOW));
        AccessPass upgraded = persistence.passes().save(AccessPass.grantedByAdmin(opened, BUYER, PassRating.ADULT, null,
                OTHER, "核实过", NOW));

        assertThat(upgraded.id()).isEqualTo(opened.id());
        assertThat(persistence.passes().findCurrent(BUYER)).hasValueSatisfying(pass -> {
            assertThat(pass.rating()).isEqualTo(PassRating.ADULT);
            assertThat(pass.method()).isEqualTo(PassMethod.ADMIN_GRANT);
            assertThat(pass.grantedBy()).isEqualTo(OTHER);
            assertThat(pass.isPermanent()).isTrue();
        });
        // 第二条未撤销的会被部分唯一索引挡住
        assertThatThrownBy(() -> persistence.passes().save(AccessPass.purchased(null, BUYER, PassRating.TEEN, null, null, NOW)))
                .hasStackTraceContaining("uk_content_access_pass_active");
    }

    @Test
    void aRevokedPassBecomesHistoryAndANewOneCanBeOpened() {
        AccessPass opened = persistence.passes().save(AccessPass.purchased(null, BUYER, PassRating.TEEN, null, null, NOW));

        persistence.passes().revoke(opened.id(), OTHER, NOW);

        assertThat(persistence.passes().findCurrent(BUYER)).isEmpty();
        AccessPass reopened = persistence.passes().save(AccessPass.purchased(null, BUYER, PassRating.MATURE, null, null, NOW));
        assertThat(reopened.id()).isNotEqualTo(opened.id());
        assertThat(persistence.jdbc().queryForObject("SELECT count(*) FROM identity.content_access_pass WHERE user_id = ?",
                Long.class, BUYER)).isEqualTo(2L);
    }

    @Test
    void plansAreReadInOrderAndSoldPlansAreCounted() {
        PassPlan second = plan("成人年卡", 2, true);
        PassPlan first = plan("成人月卡", 1, true);
        PassPlan hidden = plan("草稿", 0, false);
        purchase(first, "key-1");
        purchase(first, "key-2");

        assertThat(persistence.plans().findListed()).extracting(PassPlan::id).containsExactly(first.id(), second.id());
        assertThat(persistence.plans().findAll()).extracting(PassPlan::id).containsExactly(hidden.id(), first.id(), second.id());
        assertThat(persistence.plans().countPurchases(List.of(first.id(), second.id()))).containsExactly(entry(first.id(), 2L));
        PassPlan renamed = persistence.plans().save(new PassPlan(hidden.id(), "草稿·改", "说明", PassRating.MATURE, null,
                new WalletPrice(null, new BigDecimal("9.90")), false, 5));
        assertThat(persistence.plans().findById(hidden.id())).contains(renamed);
        assertThatThrownBy(() -> persistence.plans().delete(first.id())).hasStackTraceContaining("fk_content_access_pass_purchase_plan");
    }

    @Test
    void aPurchaseIsInsertOnlyAndAKeyIsUsedOnce() {
        PassPlan month = plan("成人月卡", 0, true);
        PassPurchase saved = purchase(month, "key-1");

        assertThat(persistence.purchases().findByIdempotencyKey(BUYER, "key-1")).contains(saved);
        assertThat(persistence.purchases().findByIdempotencyKey(OTHER, "key-1")).isEmpty();
        assertThatThrownBy(() -> purchase(month, "key-1")).hasStackTraceContaining("uk_content_access_pass_purchase_idempotency");
    }

    @Test
    void renamingAPlanDoesNotChangeThePurchasedTitle() {
        PassPlan month = plan("成人月卡", 0, true);
        purchase(month, "snapshot-title");
        persistence.plans().save(new PassPlan(month.id(), "新名称", null, month.rating(), month.durationDays(),
                month.price(), true, 0));

        var history = new JdbcPassPurchaseHistoryAdapter(new NamedParameterJdbcTemplate(persistence.jdbc()));
        assertThat(history.findByUser(BUYER, new PageWindow(0, 20)).content()).singleElement()
                .satisfies(row -> assertThat(row.name()).isEqualTo("成人月卡"));
    }

    @Test
    void incompleteRecordedPurchaseIsReadableButCannotBeReplayedAsCheckout() {
        String batch = "access-pass-query-fixture";
        persistence.jdbc().update("INSERT INTO system.data_import_batch(id,source_system,source_sha256,plan_sha256,summary)"
                + " VALUES(?, ?, repeat('a',64),repeat('b',64),'{}')", batch, batch);
        try {
            persistence.jdbc().update("""
                    INSERT INTO identity.content_access_pass_purchase(purchase_no,user_id,plan_name,max_rating,
                        duration_days,payment_method,paid_points,pass_change,expiry_known,age_attested,idempotency_key,import_batch_id)
                    VALUES('recorded-pass',?,'已成交月卡','ADULT',30,'POINTS',500,'EXTEND',false,NULL,'recorded-key',?)
                    """, BUYER, batch);
            var history = new JdbcPassPurchaseHistoryAdapter(new NamedParameterJdbcTemplate(persistence.jdbc()));
            assertThat(history.findByUser(BUYER, new PageWindow(0, 20)).content()).singleElement()
                    .satisfies(row -> {
                        assertThat(row.name()).isEqualTo("已成交月卡");
                        assertThat(row.expiryKnown()).isFalse();
                    });
            assertThatThrownBy(() -> persistence.purchases().findByIdempotencyKey(BUYER, "recorded-key"))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("已用于另一笔购买");
            assertThat(history.findByUser(OTHER, new PageWindow(0, 20)).content()).isEmpty();
        } finally {
            persistence.jdbc().update("DELETE FROM identity.content_access_pass_purchase WHERE import_batch_id=?", batch);
            persistence.jdbc().update("DELETE FROM system.data_import_batch WHERE id=?", batch);
        }
    }

    @Test
    void theTableRefusesAnAdultPurchaseWithoutAnAttestationOrWithTwoKindsOfPayment() {
        PassPlan month = plan("成人月卡", 0, true);
        String insert = "INSERT INTO identity.content_access_pass_purchase (plan_name, purchase_no, user_id, plan_id, max_rating,"
                + " payment_method, paid_points, paid_amount, pass_change, age_attested, idempotency_key)"
                + " VALUES ('test plan', ?, ?, ?, ?, 'POINTS', 500, %s, 'GRANT', ?, ?)";

        assertThatThrownBy(() -> persistence.jdbc().update(insert.formatted("NULL"), "P1", BUYER, month.id(), "ADULT", false, "k1"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_content_access_pass_purchase_age");
        assertThatThrownBy(() -> persistence.jdbc().update(insert.formatted("6.00"), "P2", BUYER, month.id(), "TEEN", false, "k2"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_content_access_pass_purchase_paid");
        assertThat(persistence.jdbc().update(insert.formatted("NULL"), "P3", BUYER, month.id(), "TEEN", false, "k3")).isEqualTo(1);
    }

    @Test
    void theBirthdayIsReadFromTheAccountWhenItIsFilledIn() {
        assertThat(persistence.birthdays().birthdayOf(BUYER)).contains(LocalDate.of(2000, 1, 2));
        assertThat(persistence.birthdays().birthdayOf(OTHER)).isEmpty();
        assertThat(persistence.birthdays().birthdayOf(404L)).isEmpty();
    }

    private PassPlan plan(String name, int sortOrder, boolean listed) {
        PassPlan saved = persistence.plans().save(new PassPlan(PassPlan.UNSAVED_ID, name, null, PassRating.ADULT, sortOrder == 2 ? 15 : 30,
                new WalletPrice(500L, null), listed, sortOrder));
        planIds.add(saved.id());
        return saved;
    }

    private PassPurchase purchase(PassPlan plan, String key) {
        return persistence.purchases().save(new PassPurchase(PassPurchase.UNSAVED_ID, "P" + System.nanoTime() % 1_000_000_000L,
                BUYER, plan.id(), plan.name(), PassRating.ADULT, 30, WalletCharge.ofPoints(500), PassChange.GRANT,
                NOW.plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.MICROS), true, key, NOW));
    }
}
