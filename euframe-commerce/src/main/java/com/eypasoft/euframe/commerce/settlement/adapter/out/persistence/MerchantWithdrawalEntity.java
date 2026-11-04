package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code commerce.merchant_withdrawal} 的持久化映射。申请的内容写下就不改，变的只有处理结果。 */
@Entity
@Table(name = "merchant_withdrawal", schema = "commerce")
class MerchantWithdrawalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "withdrawal_no", nullable = false, updatable = false, length = 40)
    private String withdrawalNo;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "amount", nullable = false, updatable = false)
    private BigDecimal amount;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "payout_method", nullable = false, updatable = false, length = 16)
    private String payoutMethod;

    /** 换主密钥时会被重新加密，所以可更新。 */
    @Column(name = "payout_account_cipher", nullable = false)
    private String payoutAccountCipher;

    @Column(name = "payout_account_mask", nullable = false, updatable = false, length = 40)
    private String payoutAccountMask;

    @Column(name = "payout_bank_name", updatable = false, length = 80)
    private String payoutBankName;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private Long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "handled_by")
    private Long handledBy;

    @Column(name = "processing_at")
    private Instant processingAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "reject_reason", length = 300)
    private String rejectReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MerchantWithdrawalEntity() {
        // JPA 要求的无参构造
    }

    MerchantWithdrawalEntity(String withdrawalNo, Long merchantId, BigDecimal amount, String payoutMethod,
                             String payoutAccountCipher, String payoutAccountMask, String payoutBankName,
                             Long requestedBy, Instant requestedAt) {
        this.withdrawalNo = withdrawalNo;
        this.merchantId = merchantId;
        this.amount = amount;
        this.payoutMethod = payoutMethod;
        this.payoutAccountCipher = payoutAccountCipher;
        this.payoutAccountMask = payoutAccountMask;
        this.payoutBankName = payoutBankName;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
    }

    void apply(String status, Long handledBy, Instant processingAt, Instant closedAt, String paymentReference,
               String rejectReason) {
        this.status = status;
        this.handledBy = handledBy;
        this.processingAt = processingAt;
        this.closedAt = closedAt;
        this.paymentReference = paymentReference;
        this.rejectReason = rejectReason;
    }

    void reseal(String payoutAccountCipher) {
        this.payoutAccountCipher = payoutAccountCipher;
    }

    Long getId() {
        return id;
    }

    String getWithdrawalNo() {
        return withdrawalNo;
    }

    Long getMerchantId() {
        return merchantId;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getStatus() {
        return status;
    }

    String getPayoutMethod() {
        return payoutMethod;
    }

    String getPayoutAccountCipher() {
        return payoutAccountCipher;
    }

    String getPayoutAccountMask() {
        return payoutAccountMask;
    }

    String getPayoutBankName() {
        return payoutBankName;
    }

    Long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    Long getHandledBy() {
        return handledBy;
    }

    Instant getProcessingAt() {
        return processingAt;
    }

    Instant getClosedAt() {
        return closedAt;
    }

    String getPaymentReference() {
        return paymentReference;
    }

    String getRejectReason() {
        return rejectReason;
    }
}
