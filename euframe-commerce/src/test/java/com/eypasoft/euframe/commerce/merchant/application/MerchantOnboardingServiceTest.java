package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.application.port.in.MerchantApplicationView;
import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantApplicationPersistencePort;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantApplication;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.commerce.merchant.domain.NewMerchant;
import com.eypasoft.euframe.commerce.merchant.domain.ShopProfile;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 编排层的职责测试：事务内的步骤顺序、前置检查、视图转换。
 *
 * <p>用手写的内存替身而不是 mock 框架：这两个端口的行为有真实约束
 * （save 要分配 id、approve 前必须先有商户），替身把这些约束写成可读的代码，
 * 比一串 when/thenReturn 更容易看出用例到底在证什么。</p>
 */
class MerchantOnboardingServiceTest {

    private static final long APPLICANT = 7L;
    private static final long REVIEWER = 9L;
    private static final Instant NOW = Instant.parse("2026-09-19T10:00:00Z");

    private InMemoryApplications applications;
    private InMemoryMerchants merchants;
    private MerchantOnboardingService service;

    @BeforeEach
    void setUp() {
        applications = new InMemoryApplications();
        merchants = new InMemoryMerchants();
        service = new MerchantOnboardingService(applications, merchants, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static ShopProfile profile() {
        return new ShopProfile("周边小铺", "亚克力立牌");
    }

    @Test
    void submittedApplicationIsStoredAsPendingUnderTheCurrentFormVersion() {
        MerchantApplicationView view = service.submit(APPLICANT, profile(), Map.of("contact", "qq:1"));

        assertThat(view.status()).isEqualTo(MerchantApplicationStatus.PENDING);
        assertThat(view.formVersion()).isEqualTo(MerchantOnboardingService.CURRENT_FORM_VERSION);
        assertThat(view.extraFields()).containsEntry("contact", "qq:1");
        assertThat(view.id()).isPositive();
    }

    @Test
    void somebodyWhoAlreadyRunsAShopIsTurnedAwayBeforeAnApplicationIsCreated() {
        merchants.owners.add(APPLICANT);

        assertThatThrownBy(() -> service.submit(APPLICANT, profile(), Map.of()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.already_onboarded");
        assertThat(applications.stored).isEmpty();
    }

    @Test
    void aSecondApplicationIsRefusedWhileOneIsStillPending() {
        service.submit(APPLICANT, profile(), Map.of());

        assertThatThrownBy(() -> service.submit(APPLICANT, profile(), Map.of()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.application_pending");
    }

    @Test
    void approvalOpensTheMerchantBeforeStampingTheDecision() {
        long applicationId = service.submit(APPLICANT, profile(), Map.of()).id();

        MerchantApplicationView approved = service.approve(applicationId, REVIEWER, "资料齐全");

        assertThat(approved.status()).isEqualTo(MerchantApplicationStatus.APPROVED);
        assertThat(approved.merchantId()).isNotNull();
        assertThat(approved.reviewedAt()).isEqualTo(NOW);
        // 商户先落库才能拿到 id 写进申请；顺序反了就只能先存一个空 id 再补。
        assertThat(merchants.created).singleElement()
                .satisfies(created -> {
                    assertThat(created.ownerUserId()).isEqualTo(APPLICANT);
                    assertThat(created.displayName()).isEqualTo("周边小铺");
                    assertThat(created.tierCode()).isEqualTo(NewMerchant.DEFAULT_TIER_CODE);
                });
    }

    @Test
    void selfReviewOrRepeatedApprovalDoesNotCreateAMerchantBeforeFailing() {
        long applicationId = service.submit(APPLICANT, profile(), Map.of()).id();

        assertThatThrownBy(() -> service.approve(applicationId, APPLICANT, "自审"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.self_review_forbidden");
        assertThat(merchants.created).isEmpty();

        service.approve(applicationId, REVIEWER, "通过");
        assertThat(merchants.created).hasSize(1);

        assertThatThrownBy(() -> service.approve(applicationId, REVIEWER, "重复通过"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.application_already_closed");
        assertThat(merchants.created).hasSize(1);
    }

    @Test
    void rejectionLeavesNoMerchantBehind() {
        long applicationId = service.submit(APPLICANT, profile(), Map.of()).id();

        MerchantApplicationView rejected = service.reject(applicationId, REVIEWER, "缺少联系方式");

        assertThat(rejected.status()).isEqualTo(MerchantApplicationStatus.REJECTED);
        assertThat(rejected.merchantId()).isNull();
        assertThat(merchants.created).isEmpty();
    }

    @Test
    void reviewingAMissingApplicationIsA404NotACrash() {
        assertThatThrownBy(() -> service.approve(4321L, REVIEWER, null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.application_not_found");
        assertThat(merchants.created).isEmpty();
    }

    @Test
    void withdrawalIsRefusedForSomebodyElsesApplication() {
        long applicationId = service.submit(APPLICANT, profile(), Map.of()).id();

        assertThatThrownBy(() -> service.withdraw(applicationId, REVIEWER))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.withdraw_forbidden");
    }

    @Test
    void theApplicantSeesTheirLatestDecisionAndNothingWhenTheyNeverApplied() {
        assertThat(service.findLatestOf(APPLICANT)).isEmpty();
        long applicationId = service.submit(APPLICANT, profile(), Map.of()).id();
        service.reject(applicationId, REVIEWER, "补充资料");

        assertThat(service.findLatestOf(APPLICANT))
                .get()
                .satisfies(view -> {
                    assertThat(view.status()).isEqualTo(MerchantApplicationStatus.REJECTED);
                    assertThat(view.reviewNote()).isEqualTo("补充资料");
                });
    }

    /** 只保留用例需要的行为：分配 id、按状态筛选、记住最后一条。 */
    private static final class InMemoryApplications implements MerchantApplicationPersistencePort {
        private final Map<Long, MerchantApplication> stored = new HashMap<>();
        private final AtomicLong sequence = new AtomicLong();

        @Override
        public boolean hasPendingApplication(long applicantUserId) {
            return stored.values().stream().anyMatch(application ->
                    application.applicantUserId() == applicantUserId
                            && application.status() == MerchantApplicationStatus.PENDING);
        }

        @Override
        public MerchantApplication save(MerchantApplication application) {
            long id = application.id() == MerchantApplication.UNSAVED_ID
                    ? sequence.incrementAndGet()
                    : application.id();
            MerchantApplication persisted = MerchantApplication.rehydrate(id, application.applicantUserId(),
                    application.profile(), application.formVersion(), application.extraFields(),
                    application.status(), application.reviewerUserId(), application.reviewNote(),
                    application.reviewedAt(), application.merchantId());
            stored.put(id, persisted);
            return persisted;
        }

        @Override
        public Optional<MerchantApplication> findById(long applicationId) {
            return Optional.ofNullable(stored.get(applicationId));
        }

        @Override
        public Optional<MerchantApplication> findLatestByApplicant(long applicantUserId) {
            return stored.values().stream()
                    .filter(application -> application.applicantUserId() == applicantUserId)
                    .max((left, right) -> Long.compare(left.id(), right.id()));
        }

        @Override
        public PageResult<MerchantApplication> findByStatus(MerchantApplicationStatus status, PageWindow window) {
            List<MerchantApplication> matched = stored.values().stream()
                    .filter(application -> application.status() == status)
                    .sorted((left, right) -> Long.compare(left.id(), right.id()))
                    .toList();
            return PageResult.of(matched, window, matched.size());
        }

        @Override
        public long countByStatus(MerchantApplicationStatus status) {
            return stored.values().stream()
                    .filter(application -> application.status() == status)
                    .count();
        }
    }

    private static final class InMemoryMerchants implements MerchantPersistencePort {
        private final List<NewMerchant> created = new ArrayList<>();
        private final List<Long> owners = new ArrayList<>();
        /** ownerUserId -> merchantId，供归属查询使用。 */
        private final Map<Long, Long> merchantIdByOwner = new LinkedHashMap<>();
        private final AtomicLong sequence = new AtomicLong();

        @Override
        public long create(NewMerchant merchant) {
            created.add(merchant);
            owners.add(merchant.ownerUserId());
            long id = sequence.incrementAndGet();
            merchantIdByOwner.put(merchant.ownerUserId(), id);
            return id;
        }

        @Override
        public boolean existsByOwner(long ownerUserId) {
            return owners.contains(ownerUserId);
        }

        @Override
        public Optional<Merchant> findByOwner(long ownerUserId) {
            // 本夹具里开出的商户一律 ACTIVE，且申请人就是店主
            return Optional.ofNullable(merchantIdByOwner.get(ownerUserId))
                    .map(id -> new Merchant(id, ownerUserId, "店铺" + id, null, null,
                            MerchantStatus.ACTIVE, "STANDARD"));
        }

        @Override
        public List<Merchant> findAllByIds(Collection<Long> merchantIds) {
            // 入驻用例不查卖家名片；真要用到时应当在对应用例里显式建档
            return List.of();
        }

        @Override
        public Merchant save(Merchant merchant) {
            throw new UnsupportedOperationException("入驻用例不应改店铺资料");
        }

        // 平台处置不在入驻用例里：调用即视为编排出错

        @Override
        public Optional<Merchant> findByIdForUpdate(long merchantId) {
            throw new UnsupportedOperationException("入驻用例不应处置店铺");
        }

        @Override
        public PageResult<Merchant> findAll(MerchantStatus status, PageWindow window) {
            throw new UnsupportedOperationException("入驻用例不应列店铺");
        }

        @Override
        public Merchant recordAdministration(Merchant merchant, MerchantEvent event) {
            throw new UnsupportedOperationException("入驻用例不应处置店铺");
        }

        @Override
        public List<MerchantEvent> findEvents(long merchantId) {
            throw new UnsupportedOperationException("入驻用例不应查处置记录");
        }

        @Override
        public List<MerchantTier> findTiers() {
            throw new UnsupportedOperationException("入驻用例不应查分级");
        }
    }
}
