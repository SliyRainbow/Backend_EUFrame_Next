package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;

import java.util.Objects;

/**
 * 封存的收款账户：方式、密文（户名与账号，用途绑定到这家店）、打码后的账号、开户行。
 *
 * <p>店铺当前的收款账户与每笔提现申请时的快照都是这个形状。明文（{@link PayoutAccount}）只在店主填写时、
 * 与平台打款时出现，存的、列表里显示的都是这一份。</p>
 *
 * @param bankName 开户行；只有银行卡有
 */
public record SealedPayoutAccount(PayoutMethod method, String accountCipher, String accountMask, String bankName) {

    public SealedPayoutAccount {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(accountCipher, "accountCipher");
        Objects.requireNonNull(accountMask, "accountMask");
    }

    /**
     * 密文的用途（附加认证数据）：绑到店铺。A 店的密文抄到 B 店那一行解不开；
     * 店铺当前的账户与它名下每笔提现的快照用同一个用途，换主密钥时按它重新加密。
     */
    public static String cipherPurpose(long merchantId) {
        return "merchant-payout:" + merchantId;
    }
}
