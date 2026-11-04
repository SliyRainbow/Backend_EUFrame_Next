package com.eypasoft.euframe.commerce.domain;

/**
 * 平台给店铺打款的方式。取值与 {@code ck_merchant_payout_account_method} 一一对应。
 *
 * <p>放在契约模块：管理后台要按它显示待打款的账户。</p>
 */
public enum PayoutMethod {

    /** 支付宝：实名 + 账号（手机号或邮箱）。 */
    ALIPAY,

    /** 银行卡：户名 + 卡号 + 开户行。 */
    BANK_CARD
}
