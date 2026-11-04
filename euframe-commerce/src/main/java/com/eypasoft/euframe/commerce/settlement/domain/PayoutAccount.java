package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Objects;

/**
 * 店铺的收款账户：平台打款打到哪。明文只在这个值对象里出现——存的是密文与打码后的账号。
 *
 * @param holderName 户名（支付宝是实名）
 * @param accountNo  账号：支付宝账号（手机号或邮箱）或银行卡号
 * @param bankName   开户行；只有银行卡有，其余为 null
 */
public record PayoutAccount(PayoutMethod method, String holderName, String accountNo, String bankName) {

    public static final int HOLDER_NAME_MAX_LENGTH = 60;
    public static final int ACCOUNT_NO_MAX_LENGTH = 64;
    public static final int BANK_NAME_MAX_LENGTH = 80;

    public PayoutAccount {
        Objects.requireNonNull(method, "method");
        holderName = requireText(holderName, HOLDER_NAME_MAX_LENGTH, "commerce.payout.holder_required", "请填写户名");
        // 卡号常被写成四位一组：空格去掉再存，打码时露的才是真正的后四位
        accountNo = requireText(accountNo, ACCOUNT_NO_MAX_LENGTH, "commerce.payout.account_required", "请填写收款账号")
                .replaceAll("\\s+", "");
        if (accountNo.length() < 4) {
            throw new BusinessException(400, "commerce.payout.account_invalid", "收款账号格式不正确");
        }
        if (method == PayoutMethod.BANK_CARD) {
            bankName = requireText(bankName, BANK_NAME_MAX_LENGTH, "commerce.payout.bank_required", "请填写开户行");
        } else {
            bankName = null;
        }
    }

    /** 打码后的账号：只露最后四位，给页面显示，也给平台在列表里认出是哪个账户。 */
    public String accountMask() {
        return "**** " + accountNo.substring(accountNo.length() - 4);
    }

    /** 户名打码：只露第一个字。 */
    public static String maskHolder(String holderName) {
        int first = holderName.offsetByCodePoints(0, 1);
        return holderName.substring(0, first) + "*".repeat(Math.max(1, holderName.codePointCount(first,
                holderName.length())));
    }

    private static String requireText(String value, int maxLength, String key, String message) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) throw new BusinessException(400, key, message);
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, key, message + "（最多 " + maxLength + " 字）");
        }
        return trimmed;
    }
}
