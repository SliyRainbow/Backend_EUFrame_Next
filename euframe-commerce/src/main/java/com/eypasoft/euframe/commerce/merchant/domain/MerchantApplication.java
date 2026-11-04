package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * 入驻申请聚合。
 *
 * <p>审核是有真实不变量的子域，所以做成充血模型而不是贫血 record：
 * 「谁能改、改成什么、改完必须留下什么痕迹」全部在这里成立一次，
 * 应用层只负责取出聚合、调用一次意图方法、写回。散落到 service 的 if 分支里，
 * 迟早出现某条路径忘了记审核人，或者对终态再审一次。</p>
 *
 * <p>与数据库约束的关系是**双保险而非重复**：这里给出可翻译的业务错误，
 * {@code ck_merchant_application_reviewed} 等约束兜住绕过领域层的写入路径。
 * 两边同时成立，缺一不可。</p>
 */
public final class MerchantApplication {

    /** 未落库的新申请用它占位，避免用 0 或 -1 这种需要读注释才知道含义的魔数。 */
    public static final long UNSAVED_ID = 0L;

    private final long id;
    private final long applicantUserId;
    private final ShopProfile profile;
    private final int formVersion;
    private final Map<String, Object> extraFields;

    private MerchantApplicationStatus status;
    private Long reviewerUserId;
    private String reviewNote;
    private Instant reviewedAt;
    private Long merchantId;

    private MerchantApplication(long id, long applicantUserId, ShopProfile profile,
                                int formVersion, Map<String, Object> extraFields,
                                MerchantApplicationStatus status, Long reviewerUserId,
                                String reviewNote, Instant reviewedAt, Long merchantId) {
        this.id = id;
        this.applicantUserId = applicantUserId;
        this.profile = Objects.requireNonNull(profile, "profile");
        this.formVersion = formVersion;
        this.extraFields = Map.copyOf(extraFields == null ? Map.of() : extraFields);
        this.status = Objects.requireNonNull(status, "status");
        this.reviewerUserId = reviewerUserId;
        this.reviewNote = reviewNote;
        this.reviewedAt = reviewedAt;
        this.merchantId = merchantId;
    }

    /** 提交一份新申请。新申请必然是待审状态，没有别的可能。 */
    public static MerchantApplication submit(long applicantUserId, ShopProfile profile,
                                             int formVersion, Map<String, Object> extraFields) {
        if (applicantUserId <= 0) throw new IllegalArgumentException("applicantUserId must be positive");
        if (formVersion < 1) throw new IllegalArgumentException("formVersion must be at least 1");
        return new MerchantApplication(UNSAVED_ID, applicantUserId, profile, formVersion, extraFields,
                MerchantApplicationStatus.PENDING, null, null, null, null);
    }

    /** 从存储重建。适配器专用：它不校验状态迁移，只还原既有事实。 */
    public static MerchantApplication rehydrate(long id, long applicantUserId, ShopProfile profile,
                                                int formVersion, Map<String, Object> extraFields,
                                                MerchantApplicationStatus status, Long reviewerUserId,
                                                String reviewNote, Instant reviewedAt, Long merchantId) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated application needs a persisted id");
        return new MerchantApplication(id, applicantUserId, profile, formVersion, extraFields,
                status, reviewerUserId, reviewNote, reviewedAt, merchantId);
    }

    /**
     * 审核通过，并绑定刚开出的商户。
     *
     * @param merchantId 审核通过时创建的商户主体 id，必须已落库
     */
    public void approve(long reviewerUserId, long merchantId, String note, Instant reviewedAt) {
        requirePending();
        requireReviewer(reviewerUserId);
        if (merchantId <= 0) {
            throw new IllegalStateException("approving an application requires the created merchant id");
        }
        this.status = MerchantApplicationStatus.APPROVED;
        this.merchantId = merchantId;
        recordReview(reviewerUserId, note, reviewedAt);
    }

    /** 审核驳回。必须说明理由——申请人拿不到理由就只能反复盲目重交。 */
    public void reject(long reviewerUserId, String reason, Instant reviewedAt) {
        requirePending();
        requireReviewer(reviewerUserId);
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(400, "commerce.merchant.reject_reason_required", "驳回时必须填写理由");
        }
        this.status = MerchantApplicationStatus.REJECTED;
        recordReview(reviewerUserId, reason, reviewedAt);
    }

    /** 申请人自行撤回。撤回不是审核，因此不记审核人。 */
    public void withdraw(long requestedByUserId) {
        requirePending();
        if (requestedByUserId != applicantUserId) {
            throw new BusinessException(403, "commerce.merchant.withdraw_forbidden", "只能撤回自己的入驻申请");
        }
        this.status = MerchantApplicationStatus.WITHDRAWN;
    }

    private void requirePending() {
        if (status.isTerminal()) {
            throw new BusinessException(409, "commerce.merchant.application_already_closed", "该入驻申请已结束，无法再次处理");
        }
    }

    private void requireReviewer(long reviewerUserId) {
        if (reviewerUserId <= 0) throw new IllegalArgumentException("reviewerUserId must be positive");
        if (reviewerUserId == applicantUserId) {
            throw new BusinessException(403, "commerce.merchant.self_review_forbidden", "不能审核自己提交的入驻申请");
        }
    }

    private void recordReview(long reviewerUserId, String note, Instant reviewedAt) {
        this.reviewerUserId = reviewerUserId;
        this.reviewNote = note == null || note.isBlank() ? null : note.strip();
        this.reviewedAt = Objects.requireNonNull(reviewedAt, "reviewedAt");
    }

    public long id() {
        return id;
    }

    public long applicantUserId() {
        return applicantUserId;
    }

    public ShopProfile profile() {
        return profile;
    }

    public int formVersion() {
        return formVersion;
    }

    public Map<String, Object> extraFields() {
        return extraFields;
    }

    public MerchantApplicationStatus status() {
        return status;
    }

    public Long reviewerUserId() {
        return reviewerUserId;
    }

    public String reviewNote() {
        return reviewNote;
    }

    public Instant reviewedAt() {
        return reviewedAt;
    }

    public Long merchantId() {
        return merchantId;
    }
}
