package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 商品头图视频、图册与参数列表，按输入顺序规范化连续序号。
 *
 * <p>与 {@link ProductListing} 采用相同的商户编辑和审核规则。
 * 头图视频可空，参数名在商品内唯一，图片和参数均保持有序。</p>
 */
public record ProductMedia(String videoUrl, List<String> imageUrls, List<ProductAttribute> attributes) {

    public static final int VIDEO_URL_MAX_LENGTH = 500;
    public static final int IMAGE_URL_MAX_LENGTH = 500;
    public static final int ATTRIBUTE_NAME_MAX_LENGTH = 40;
    public static final int ATTRIBUTE_VALUE_MAX_LENGTH = 200;
    /** 图册上限：老站最多的一件是 11 张；给到 20 留足余量，同时挡住"整本画册传进来"。 */
    public static final int MAX_IMAGES = 20;
    public static final int MAX_ATTRIBUTES = 30;

    private static final ProductMedia EMPTY = new ProductMedia(null, List.of(), List.of());

    public ProductMedia(List<String> imageUrls, List<ProductAttribute> attributes) {
        this(null, imageUrls, attributes);
    }

    public ProductMedia {
        videoUrl = normalizeVideoUrl(videoUrl);
        imageUrls = normalizeImages(imageUrls);
        attributes = normalizeAttributes(attributes);
    }

    /** 没有头图视频、图册与参数的空媒体形态。 */
    public static ProductMedia empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return videoUrl == null && imageUrls.isEmpty() && attributes.isEmpty();
    }

    private static String normalizeVideoUrl(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > VIDEO_URL_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.video_url_too_long", "商品介绍视频地址过长");
        }
        return trimmed;
    }

    private static List<String> normalizeImages(List<String> values) {
        if (values == null || values.isEmpty()) return List.of();
        List<String> cleaned = new ArrayList<>(values.size());
        for (String value : values) {
            String url = value == null ? "" : value.strip();
            // 静默丢空串而不是报错：调用方常从表单收集，中间留了空位是常事，
            // 报错等于要求前端先自己清一遍。重复的图同理——保留首次出现的位置。
            if (url.isEmpty() || cleaned.contains(url)) continue;
            if (url.length() > IMAGE_URL_MAX_LENGTH) {
                throw new BusinessException(400, "commerce.product.image_url_too_long", "商品图地址过长");
            }
            cleaned.add(url);
        }
        if (cleaned.size() > MAX_IMAGES) {
            throw new BusinessException(400, "commerce.product.too_many_images", "商品图数量超出上限");
        }
        return List.copyOf(cleaned);
    }

    private static List<ProductAttribute> normalizeAttributes(List<ProductAttribute> values) {
        if (values == null || values.isEmpty()) return List.of();
        // 按参数名去重并保序：LinkedHashMap 的 putIfAbsent 语义正好是"保留首次出现的那行"。
        Map<String, ProductAttribute> byName = new LinkedHashMap<>();
        for (ProductAttribute attribute : values) {
            if (attribute == null) continue;
            byName.putIfAbsent(attribute.name(), attribute);
        }
        if (byName.size() > MAX_ATTRIBUTES) {
            throw new BusinessException(400, "commerce.product.too_many_attributes", "商品参数数量超出上限");
        }
        return List.copyOf(byName.values());
    }

    /**
     * 一行商品参数。
     *
     * @param name  参数名，如"尺寸"
     * @param value 参数值，如"40×80cm"
     */
    public record ProductAttribute(String name, String value) {

        public ProductAttribute {
            name = require(name, ATTRIBUTE_NAME_MAX_LENGTH,
                    "commerce.product.attribute_name_required", "商品参数名不能为空",
                    "commerce.product.attribute_name_too_long", "商品参数名过长");
            value = require(value, ATTRIBUTE_VALUE_MAX_LENGTH,
                    "commerce.product.attribute_value_required", "商品参数值不能为空",
                    "commerce.product.attribute_value_too_long", "商品参数值过长");
        }

        private static String require(String raw, int maxLength,
                                      String emptyKey, String emptyMessage,
                                      String tooLongKey, String tooLongMessage) {
            String trimmed = raw == null ? "" : raw.strip();
            if (trimmed.isEmpty()) throw new BusinessException(400, emptyKey, emptyMessage);
            if (trimmed.length() > maxLength) throw new BusinessException(400, tooLongKey, tooLongMessage);
            return trimmed;
        }
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ProductMedia media)) return false;
        return Objects.equals(videoUrl, media.videoUrl)
                && imageUrls.equals(media.imageUrls)
                && attributes.equals(media.attributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(videoUrl, imageUrls, attributes);
    }
}
