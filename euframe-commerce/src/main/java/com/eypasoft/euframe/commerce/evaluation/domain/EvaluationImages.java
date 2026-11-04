package com.eypasoft.euframe.commerce.evaluation.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.UploadedImageUrls;

import java.util.ArrayList;
import java.util.List;

/**
 * 评价晒图：买家上传的一组图片地址，顺序即上传顺序。
 *
 * <p>与商户图册（{@code ProductMedia}）不同，这里的地址来自<strong>不可信的买家</strong>，
 * 且会原样出现在公开的商品页上，所以多一道地址形态校验（{@link UploadedImageUrls}）：
 * 只接受本站上传接口能返回的地址。数据库里有同构的 CHECK（{@code ck_product_evaluation_image_url}）兜底。</p>
 */
public record EvaluationImages(List<String> urls) {

    /** 九宫格：与主流平台的晒图上限一致，一屏也正好排得下。 */
    public static final int MAX_IMAGES = 9;
    public static final int URL_MAX_LENGTH = 500;

    private static final EvaluationImages NONE = new EvaluationImages(List.of());

    public EvaluationImages {
        urls = normalize(urls);
    }

    public static EvaluationImages none() {
        return NONE;
    }

    public boolean isEmpty() {
        return urls.isEmpty();
    }

    private static List<String> normalize(List<String> values) {
        if (values == null || values.isEmpty()) return List.of();
        List<String> cleaned = new ArrayList<>(values.size());
        for (String value : values) {
            String url = value == null ? "" : value.strip();
            // 空位与重复静默丢弃（同一张图传两次是常见手滑），与商户图册同一口径
            if (url.isEmpty() || cleaned.contains(url)) continue;
            if (url.length() > URL_MAX_LENGTH) {
                throw new BusinessException(400, "commerce.evaluation.image_url_too_long", "评价图片地址过长");
            }
            if (!UploadedImageUrls.isAcceptable(url)) {
                throw new BusinessException(400, "commerce.evaluation.image_url_invalid", "评价图片地址无效");
            }
            cleaned.add(url);
        }
        if (cleaned.size() > MAX_IMAGES) {
            throw new BusinessException(400, "commerce.evaluation.too_many_images",
                    "评价图片最多 " + MAX_IMAGES + " 张");
        }
        return List.copyOf(cleaned);
    }
}
