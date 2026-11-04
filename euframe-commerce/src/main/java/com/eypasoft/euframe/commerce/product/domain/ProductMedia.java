package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 商品的图册与参数表：详情页上"看清楚这件东西"所需的那部分内容。
 *
 * <p>与 {@link ProductListing} 分成两个值对象只是为了各自的校验规则清爽，
 * <strong>不代表两者的审核待遇不同</strong>：图册和参数同样是买家看到的内容，
 * 图片更是违规内容最常出现的地方。所以它跟标题描述走同一个入口
 * （{@code Product.editByMerchant}）、同一条审核规则——否则"先上架干净的图、
 * 过审后再换掉"就是一条绕过审核的通路，正是描述那条规则要堵的东西。</p>
 *
 * <p>两者都是<strong>有序</strong>列表，顺序即买家看到的顺序。构造时按入参顺序重排序号
 * （0、1、2…），不接受调用方自带的序号：外部传进来的序号可能有空洞或重复，
 * 而 {@code uk_product_image_order} 不接受重复，让它走到数据库才失败毫无意义。</p>
 *
 * <p>参数名在同一件商品内唯一。重复的名字在表格里就是两行"尺寸"，买家无从判断哪行作数。</p>
 */
public record ProductMedia(List<String> imageUrls, List<ProductAttribute> attributes) {

    public static final int IMAGE_URL_MAX_LENGTH = 500;
    public static final int ATTRIBUTE_NAME_MAX_LENGTH = 40;
    public static final int ATTRIBUTE_VALUE_MAX_LENGTH = 200;
    /** 图册上限：老站最多的一件是 11 张；给到 20 留足余量，同时挡住"整本画册传进来"。 */
    public static final int MAX_IMAGES = 20;
    public static final int MAX_ATTRIBUTES = 30;

    private static final ProductMedia EMPTY = new ProductMedia(List.of(), List.of());

    public ProductMedia {
        imageUrls = normalizeImages(imageUrls);
        attributes = normalizeAttributes(attributes);
    }

    /** 没有图册也没有参数——虚拟商品与刚建的草稿都是这个形态。 */
    public static ProductMedia empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return imageUrls.isEmpty() && attributes.isEmpty();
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
        return imageUrls.equals(media.imageUrls) && attributes.equals(media.attributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(imageUrls, attributes);
    }
}
