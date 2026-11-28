package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.WalletRechargeAmount;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Buyer-visible wallet shortcuts and plain-text instructions from the payment settings. */
public record RechargeDisplaySettings(List<String> presetAmounts, String notice) {

    private static final List<String> DEFAULT_PRESETS = List.of("10", "20", "50", "100", "200", "500");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]{1,5}(?:\\.[0-9]{1,2})?");

    static RechargeDisplaySettings read(Map<String, Object> settings) {
        Object raw = settings.getOrDefault("rechargePresetAmounts", DEFAULT_PRESETS);
        if (!(raw instanceof List<?> values) || values.size() > 12) {
            throw new BusinessException("充值预设金额须为列表，最多 12 项");
        }
        var amounts = new LinkedHashSet<String>();
        for (Object value : values) {
            if (!(value instanceof String text) || !DECIMAL.matcher(text).matches()) {
                throw new BusinessException("充值预设金额须为十进制金额字符串，最多两位小数");
            }
            BigDecimal amount = new BigDecimal(text);
            if (!WalletRechargeAmount.isPositiveCentAmount(amount) || amount.compareTo(WalletRechargeAmount.MAXIMUM) > 0) {
                throw new BusinessException("充值预设金额须在 0.01 至 " + WalletRechargeAmount.MAXIMUM.toPlainString() + " 元之间");
            }
            if (!amounts.add(amount.stripTrailingZeros().toPlainString())) {
                throw new BusinessException("充值预设金额不能重复");
            }
        }
        Object notice = settings.getOrDefault("rechargeNotice", "");
        if (!(notice instanceof String text) || text.length() > 500) {
            throw new BusinessException("充值提醒须为 500 字以内的文本");
        }
        return new RechargeDisplaySettings(List.copyOf(amounts), text.strip());
    }
}
