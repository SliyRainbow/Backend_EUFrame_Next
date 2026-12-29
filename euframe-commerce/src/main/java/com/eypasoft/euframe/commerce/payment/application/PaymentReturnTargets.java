package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Validates optional mobile custom-scheme return targets for online payment handoff.
 *
 * <p>Only strictly allowlisted app return callbacks ({@code eypa://payment/return} and
 * {@code eypa-dev://payment/return}) are accepted; omitted or blank values fall back to
 * the existing web storefront return URLs.</p>
 */
final class PaymentReturnTargets {

    private static final Set<String> ALLOWED_SCHEMES = Set.of("eypa", "eypa-dev");
    private static final String ALLOWED_HOST = "payment";
    private static final String ALLOWED_PATH = "/return";

    private PaymentReturnTargets() {
    }

    static String resolveOrderReturnUrl(String siteUrl, long orderId, String returnTarget) {
        String customBase = normalizeMobileReturnTarget(returnTarget);
        if (customBase != null) {
            return customBase + "?orderId=" + orderId;
        }
        return stripTrailingSlash(siteUrl) + "/market/pay/result?orderId=" + orderId;
    }

    static String resolvePaymentGroupReturnUrl(String siteUrl, long groupId, String returnTarget) {
        String customBase = normalizeMobileReturnTarget(returnTarget);
        if (customBase != null) {
            return customBase + "?groupId=" + groupId;
        }
        return stripTrailingSlash(siteUrl) + "/market/pay/result?groupId=" + groupId;
    }

    static String resolveRechargeReturnUrl(String siteUrl, String payNo, String returnTarget) {
        String customBase = normalizeMobileReturnTarget(returnTarget);
        if (customBase != null) {
            return customBase + "?payNo=" + payNo;
        }
        return stripTrailingSlash(siteUrl) + "/account/wallet?payNo=" + payNo;
    }

    static String normalizeMobileReturnTarget(String returnTarget) {
        if (returnTarget == null || returnTarget.isBlank()) {
            return null;
        }
        String candidate = returnTarget.trim();
        URI parsed;
        try {
            parsed = URI.create(candidate);
        } catch (IllegalArgumentException invalid) {
            throw invalidReturnTarget();
        }
        String scheme = parsed.getScheme() == null ? null : parsed.getScheme().toLowerCase(Locale.ROOT);
        String host = parsed.getHost() == null ? null : parsed.getHost().toLowerCase(Locale.ROOT);
        if (scheme == null || !ALLOWED_SCHEMES.contains(scheme)
                || !ALLOWED_HOST.equals(host)
                || !ALLOWED_PATH.equals(parsed.getPath())
                || parsed.getPort() != -1
                || parsed.getRawUserInfo() != null
                || parsed.getRawQuery() != null
                || parsed.getRawFragment() != null) {
            throw invalidReturnTarget();
        }
        return scheme + "://" + ALLOWED_HOST + ALLOWED_PATH;
    }

    private static String stripTrailingSlash(String siteUrl) {
        if (siteUrl == null) {
            return "";
        }
        String trimmed = siteUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static BusinessException invalidReturnTarget() {
        return new BusinessException(400, "commerce.payment.invalid_return_target", "无效的支付回跳地址");
    }
}
