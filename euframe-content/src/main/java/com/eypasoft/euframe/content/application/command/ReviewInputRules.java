package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;

import java.util.Locale;

/** 审核输入的通用规则：审核、下架、删除共用，同一条规则只写一处，报错口径一致。 */
final class ReviewInputRules {

    static final int MAX_REASON_LENGTH = 500;
    static final int MAX_NOTE_LENGTH = 1000;

    private ReviewInputRules() {
    }

    /** 驳回必须写具体原因；过长的截断而不是报错——审核员已经写完的理由不该因为字数被打回 */
    static String requireReason(String reason) {
        String normalized = truncated(reason, MAX_REASON_LENGTH);
        if (normalized == null) throw new BusinessException("请填写具体原因，作者会在通知里看到它");
        return normalized;
    }

    /** 驳回必须选原因分类，通过时不记分类 */
    static String reasonCode(String code, ManageContentUseCase.ReviewDecision decision) {
        if (decision == ManageContentUseCase.ReviewDecision.APPROVE) return null;
        return requireReasonCode(code);
    }

    /** 驳回、下架、删除都要选原因分类，作者收到的通知与审核记录按它归类 */
    static String requireReasonCode(String code) {
        String normalized = truncated(code, 64);
        if (normalized == null) throw new BusinessException("请选择原因分类");
        return normalized.toUpperCase(Locale.ROOT);
    }

    static String truncated(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }
}
