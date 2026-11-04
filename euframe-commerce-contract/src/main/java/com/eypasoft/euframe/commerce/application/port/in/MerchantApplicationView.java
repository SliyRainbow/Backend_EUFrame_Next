package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;

import java.time.Instant;
import java.util.Map;

/**
 * 入驻申请的只读投影，供审核台与申请人查询共用。
 *
 * <p>刻意不是聚合本身：聚合带着状态迁移方法，暴露出去等于把「谁能改这份申请」
 * 的答案交给调用方；调用方要改，只能走 {@link ReviewMerchantApplicationUseCase}。</p>
 *
 * @param extraFields 按 {@code formVersion} 解释的扩展材料，结构随表单版本变化
 */
public record MerchantApplicationView(
        long id,
        long applicantUserId,
        String shopName,
        String intendedProducts,
        int formVersion,
        Map<String, Object> extraFields,
        MerchantApplicationStatus status,
        Long reviewerUserId,
        String reviewNote,
        Instant reviewedAt,
        Long merchantId
) {
    public MerchantApplicationView {
        extraFields = Map.copyOf(extraFields == null ? Map.of() : extraFields);
    }
}
