package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 商品的描述性内容：商户填写、买家看到的那部分。
 *
 * <p>与状态、库存、价格分开成值对象，是因为它们的变更含义不同——改标题要重新过审，
 * 改库存不用。把它们混在一个可变对象里，"这次改动要不要重新审核"就只能靠调用方自觉。</p>
 *
 * <p>长度上限与 {@code commerce.product} 的列宽一致：在这里报可读的业务错误，
 * 而不是让超长值一路走到数据库抛截断异常。</p>
 *
 * @param title       商品标题
 * @param subtitle    副标题／卖点，可空
 * @param description 详情，可空；富文本由上层负责消毒后传入
 * @param coverUrl    封面图地址，可空
 * @param categoryId  所属分类，可空（未分类）
 */
public record ProductListing(String title, String subtitle, String description,
                             String coverUrl, Long categoryId) {

    public static final int TITLE_MAX_LENGTH = 120;
    public static final int SUBTITLE_MAX_LENGTH = 200;
    public static final int COVER_URL_MAX_LENGTH = 500;

    public ProductListing {
        title = requireTitle(title);
        subtitle = optional(subtitle, SUBTITLE_MAX_LENGTH,
                "commerce.product.subtitle_too_long", "商品副标题过长");
        coverUrl = optional(coverUrl, COVER_URL_MAX_LENGTH,
                "commerce.product.cover_url_too_long", "封面地址过长");
        // description 是 text 列，不设长度上限；仅把空白串归一成 null，
        // 免得"有描述但全是空格"和"没有描述"在展示层分化成两种情况。
        description = blankToNull(description);
        if (categoryId != null && categoryId <= 0) {
            throw new IllegalArgumentException("categoryId must be positive when present");
        }
    }

    private static String requireTitle(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, "commerce.product.title_required", "商品标题不能为空");
        }
        if (trimmed.length() > TITLE_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.title_too_long", "商品标题过长");
        }
        return trimmed;
    }

    private static String optional(String value, int maxLength, String tooLongKey, String tooLongMessage) {
        String trimmed = blankToNull(value);
        if (trimmed != null && trimmed.length() > maxLength) {
            throw new BusinessException(400, tooLongKey, tooLongMessage);
        }
        return trimmed;
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
