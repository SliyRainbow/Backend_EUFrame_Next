package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.service.SecretCipher;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 换配置主密钥时，把收款账户与提现快照的密文用新密钥重新加密（与系统模块对后台凭据的做法一致）。
 *
 * <p>只在配了上一把密钥（{@link SecretCipher#rotationConfigured}）时运行，在应用启动、对外提供服务之前完成；
 * 整批在一个事务里，任何一行解不开都回滚并让启动失败——绝不留下一半新一半旧、之后摘掉旧密钥就再也解不开的数据。</p>
 */
@Component
class PayoutCipherRotation implements InitializingBean {

    private final MerchantPayoutAccountRepository accounts;
    private final MerchantWithdrawalRepository withdrawals;
    private final SecretCipher cipher;
    private final TransactionTemplate transaction;

    PayoutCipherRotation(MerchantPayoutAccountRepository accounts, MerchantWithdrawalRepository withdrawals,
                         SecretCipher cipher, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.withdrawals = withdrawals;
        this.cipher = cipher;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void afterPropertiesSet() {
        if (!cipher.rotationConfigured()) return;
        transaction.executeWithoutResult(status -> {
            for (MerchantPayoutAccountEntity account : accounts.findAll()) {
                account.reseal(reseal(account.getMerchantId(), account.getAccountCipher()));
            }
            for (MerchantWithdrawalEntity withdrawal : withdrawals.findAll()) {
                withdrawal.reseal(reseal(withdrawal.getMerchantId(), withdrawal.getPayoutAccountCipher()));
            }
        });
    }

    private String reseal(long merchantId, String sealed) {
        String purpose = SealedPayoutAccount.cipherPurpose(merchantId);
        return cipher.encrypt(purpose, cipher.decrypt(purpose, sealed));
    }
}
