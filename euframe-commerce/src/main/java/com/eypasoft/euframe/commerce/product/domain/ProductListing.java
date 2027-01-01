package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.commerce.common.CommerceTextRules;

/**
 * 商品标题、描述及分类等展示内容。
 *
 * <p>内容变更须执行商品审核规则；长度校验与数据库列约束一致。</p>
 *
 * @param title       商品标题
 * @param subtitle    副标题／卖点，可空
 * @param description 详情，可空；HTML 由应用用例经净化端口处理后传入
 * @param coverUrl    封面图地址，可空
 * @param categoryId  所属分类，可空（未分类）
 */
public record ProductListing(String title, String subtitle, String description,
                             String coverUrl, Long categoryId) {

    public static final int TITLE_MAX_LENGTH = 120;
    public static final int SUBTITLE_MAX_LENGTH = 200;
    public static final int COVER_URL_MAX_LENGTH = 500;
    public static final int DESCRIPTION_MAX_LENGTH = 300_000;
    public static final int DESCRIPTION_MAX_IMAGES = 60;

    public ProductListing {
        title = CommerceTextRules.requireText(title, TITLE_MAX_LENGTH,
                "commerce.product.title_required", "商品标题不能为空",
                "commerce.product.title_too_long", "商品标题过长");
        subtitle = CommerceTextRules.optionalText(subtitle, SUBTITLE_MAX_LENGTH,
                "commerce.product.subtitle_too_long", "商品副标题过长");
        coverUrl = CommerceTextRules.optionalText(coverUrl, COVER_URL_MAX_LENGTH,
                "commerce.product.cover_url_too_long", "封面地址过长");
        // 正文统一存储 HTML，写入时由应用层执行长度、净化和图片权限校验。
        description = blankToNull(description);
        if (categoryId != null && categoryId <= 0) {
            throw new IllegalArgumentException("categoryId must be positive when present");
        }
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
