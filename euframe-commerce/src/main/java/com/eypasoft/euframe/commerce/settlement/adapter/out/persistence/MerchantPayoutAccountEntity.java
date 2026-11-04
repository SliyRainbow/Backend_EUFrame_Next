package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/** {@code commerce.merchant_payout_account} 的持久化映射。主键就是店铺 id：一家店一份。 */
@Entity
@Table(name = "merchant_payout_account", schema = "commerce")
class MerchantPayoutAccountEntity {

    @Id
    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "method", nullable = false, length = 16)
    private String method;

    @Column(name = "account_cipher", nullable = false)
    private String accountCipher;

    @Column(name = "account_mask", nullable = false, length = 40)
    private String accountMask;

    @Column(name = "bank_name", length = 80)
    private String bankName;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MerchantPayoutAccountEntity() {
        // JPA 要求的无参构造
    }

    MerchantPayoutAccountEntity(Long merchantId) {
        this.merchantId = merchantId;
    }

    void apply(String method, String accountCipher, String accountMask, String bankName, Instant updatedAt) {
        this.method = method;
        this.accountCipher = accountCipher;
        this.accountMask = accountMask;
        this.bankName = bankName;
        this.updatedAt = updatedAt;
    }

    /** 换主密钥时只换密文，其余不动。 */
    void reseal(String accountCipher) {
        this.accountCipher = accountCipher;
    }

    Long getMerchantId() {
        return merchantId;
    }

    String getMethod() {
        return method;
    }

    String getAccountCipher() {
        return accountCipher;
    }

    String getAccountMask() {
        return accountMask;
    }

    String getBankName() {
        return bankName;
    }
}
