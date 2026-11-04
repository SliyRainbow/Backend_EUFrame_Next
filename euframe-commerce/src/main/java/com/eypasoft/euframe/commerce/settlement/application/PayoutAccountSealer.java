package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.service.SecretCipher;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 收款账户的封存与开启：户名与账号一起加密，用途绑定到这家店（{@link SealedPayoutAccount#cipherPurpose}）——
 * 密文抄到别的店那一行解不开。打码与开户行明文另存，页面显示不需要解密。
 */
@Component
class PayoutAccountSealer {

    private static final String HOLDER = "holderName";
    private static final String ACCOUNT = "accountNo";

    private final SecretCipher cipher;

    PayoutAccountSealer(SecretCipher cipher) {
        this.cipher = cipher;
    }

    SealedPayoutAccount seal(long merchantId, PayoutAccount account) {
        String sealed = cipher.encrypt(SealedPayoutAccount.cipherPurpose(merchantId),
                Map.of(HOLDER, account.holderName(), ACCOUNT, account.accountNo()));
        return new SealedPayoutAccount(account.method(), sealed, account.accountMask(), account.bankName());
    }

    PayoutAccount open(long merchantId, SealedPayoutAccount sealed) {
        Map<String, String> secrets = cipher.decrypt(SealedPayoutAccount.cipherPurpose(merchantId),
                sealed.accountCipher());
        return new PayoutAccount(sealed.method(), secrets.get(HOLDER), secrets.get(ACCOUNT), sealed.bankName());
    }

    /** 店主看自己的账户：户名只露第一个字，账号只露后四位。 */
    String maskedHolderOf(long merchantId, SealedPayoutAccount sealed) {
        return PayoutAccount.maskHolder(open(merchantId, sealed).holderName());
    }
}
