package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class MerchantApplicationTest {

    private static final long APPLICANT = 7L;
    private static final long REVIEWER = 9L;
    private static final Instant REVIEWED_AT = Instant.parse("2026-09-19T10:15:30Z");

    private static MerchantApplication pending() {
        return MerchantApplication.rehydrate(1L, APPLICANT, profile(), 1, Map.of(),
                MerchantApplicationStatus.PENDING, null, null, null, null);
    }

    private static ShopProfile profile() {
        return new ShopProfile("小马周边小铺", "亚克力立牌、徽章");
    }

    @Test
    void submittedApplicationStartsPendingWithNoReviewTrace() {
        MerchantApplication application = MerchantApplication.submit(APPLICANT, profile(), 1, null);

        assertThat(application.status()).isEqualTo(MerchantApplicationStatus.PENDING);
        assertThat(application.id()).isEqualTo(MerchantApplication.UNSAVED_ID);
        assertThat(application.reviewerUserId()).isNull();
        assertThat(application.reviewedAt()).isNull();
        assertThat(application.merchantId()).isNull();
        assertThat(application.extraFields()).isEmpty();
    }

    @Test
    void approvalBindsTheCreatedMerchantAndRecordsWhoReviewedIt() {
        MerchantApplication application = pending();

        application.approve(REVIEWER, 42L, "  资料齐全  ", REVIEWED_AT);

        assertThat(application.status()).isEqualTo(MerchantApplicationStatus.APPROVED);
        assertThat(application.merchantId()).isEqualTo(42L);
        assertThat(application.reviewerUserId()).isEqualTo(REVIEWER);
        assertThat(application.reviewedAt()).isEqualTo(REVIEWED_AT);
        // 备注两端空白要裁掉：审核台的输入框很容易带进来，展示时不该多出缩进。
        assertThat(application.reviewNote()).isEqualTo("资料齐全");
    }

    @Test
    void approvalWithoutAMerchantIdIsAProgrammingErrorNotAUserFacingOne() {
        // 缺商户 id 说明调用方漏了建商户那一步，属于代码缺陷，不该翻译成业务提示给用户看。
        assertThatThrownBy(() -> pending().approve(REVIEWER, 0L, null, REVIEWED_AT))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectionRequiresAReasonSoTheApplicantKnowsWhatToFix() {
        assertThatThrownBy(() -> pending().reject(REVIEWER, "   ", REVIEWED_AT))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.reject_reason_required");
    }

    @Test
    void rejectionKeepsTheReviewTraceButNeverBindsAMerchant() {
        MerchantApplication application = pending();

        application.reject(REVIEWER, "缺少联系方式", REVIEWED_AT);

        assertThat(application.status()).isEqualTo(MerchantApplicationStatus.REJECTED);
        assertThat(application.reviewerUserId()).isEqualTo(REVIEWER);
        assertThat(application.merchantId()).isNull();
    }

    @Test
    void nobodyCanReviewTheirOwnApplication() {
        assertThatThrownBy(() -> pending().approve(APPLICANT, 42L, null, REVIEWED_AT))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.self_review_forbidden");
    }

    @Test
    void onlyTheApplicantCanWithdraw() {
        assertThatThrownBy(() -> pending().withdraw(REVIEWER))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.withdraw_forbidden");

        assertThatCode(() -> pending().withdraw(APPLICANT)).doesNotThrowAnyException();
    }

    @Test
    void aClosedApplicationCannotBeReviewedAgainByAnyRoute() {
        for (MerchantApplicationStatus terminal : new MerchantApplicationStatus[]{
                MerchantApplicationStatus.APPROVED,
                MerchantApplicationStatus.REJECTED,
                MerchantApplicationStatus.WITHDRAWN}) {
            MerchantApplication closed = MerchantApplication.rehydrate(1L, APPLICANT, profile(), 1, Map.of(),
                    terminal, null, null, null, null);

            assertThatThrownBy(() -> closed.approve(REVIEWER, 42L, null, REVIEWED_AT))
                    .as("approve %s", terminal)
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("messageKey", "commerce.merchant.application_already_closed");
            assertThatThrownBy(() -> closed.reject(REVIEWER, "x", REVIEWED_AT))
                    .as("reject %s", terminal)
                    .isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> closed.withdraw(APPLICANT))
                    .as("withdraw %s", terminal)
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void extraFieldsAreDefensivelyCopiedSoCallersCannotMutateTheAggregate() {
        java.util.Map<String, Object> mutable = new java.util.HashMap<>();
        mutable.put("contact", "qq:123");
        MerchantApplication application = MerchantApplication.submit(APPLICANT, profile(), 2, mutable);

        mutable.put("licence", "injected-after-construction");

        assertThat(application.extraFields()).containsOnlyKeys("contact");
    }
}
