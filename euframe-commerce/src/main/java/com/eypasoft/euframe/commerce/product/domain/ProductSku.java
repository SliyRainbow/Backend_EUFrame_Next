package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Objects;

/**
 * 可售卖、可计价、可扣库存的最小单元。{@link Product} 聚合内的实体。
 *
 * <p>单规格商品也有且只有一条 SKU。多这一层看似冗余，但省掉了"下单时先判断这个商品
 * 有没有规格"的分支——订单行永远指向 SKU，价格与库存永远只有一个所在地。</p>
 *
 * <p>只能经由 {@link Product} 取得与修改：「在售商品至少留一条可买的规格」这类规则
 * 要看全部规格，只有聚合根拿得全信息。</p>
 */
public final class ProductSku {

    /** 未落库的新 SKU 用它占位，与 {@link Product#UNSAVED_ID} 同义。 */
    public static final long UNSAVED_ID = 0L;

    public static final int SKU_CODE_MAX_LENGTH = 64;
    public static final int DISPLAY_NAME_MAX_LENGTH = 80;
    /** 与 product.cover_url 同宽：规格图与封面图是同一种东西，只是挂在规格上。 */
    public static final int IMAGE_URL_MAX_LENGTH = 500;
    /** 单条规格的库存上限：挡住手误多打的几个 0，也让回补库存的加法远离 integer 列的上限。 */
    public static final int MAX_STOCK_QUANTITY = 1_000_000;

    private final long id;
    private String skuCode;
    private String displayName;
    private String imageUrl;
    private SkuPricing pricing;
    /**
     * null 表示不限量。用"没有上界"而不是布尔标记，让"不限量但只剩 0 件"无法被表达。
     * 新建与调库存都必须给数量（见 {@link Product#addSku}），null 只出现在早先建的规格上。
     */
    private Integer stockQuantity;
    private int position;
    private boolean active;

    private ProductSku(long id, String skuCode, String displayName, String imageUrl, SkuPricing pricing,
                       Integer stockQuantity, int position, boolean active) {
        this.id = id;
        this.skuCode = normalizeCode(skuCode);
        this.displayName = requireDisplayName(displayName);
        this.imageUrl = optionalImage(imageUrl);
        this.pricing = Objects.requireNonNull(pricing, "pricing");
        this.stockQuantity = requireNonNegativeStock(stockQuantity);
        this.position = position;
        this.active = active;
    }

    /** 新建一条 SKU。 */
    public static ProductSku create(String skuCode, String displayName, SkuPricing pricing,
                                    Integer stockQuantity, int position, String imageUrl) {
        return new ProductSku(UNSAVED_ID, skuCode, displayName, imageUrl, pricing,
                requireStockWithinLimit(stockQuantity), position, true);
    }

    /** 从存储重建。适配器专用：不校验迁移规则，只还原既有事实。 */
    public static ProductSku rehydrate(long id, String skuCode, String displayName, SkuPricing pricing,
                                       Integer stockQuantity, int position, boolean active, String imageUrl) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated sku needs a persisted id");
        return new ProductSku(id, skuCode, displayName, imageUrl, pricing, stockQuantity,
                position, active);
    }

    /** 创建当前规格的独立值副本，防止跨快照共享可变引用。 */
    ProductSku copy() {
        return new ProductSku(id, skuCode, displayName, imageUrl, pricing, stockQuantity, position, active);
    }

    /** 改价。
     *
     * <p>刻意<strong>不</strong>触发重新审核：商品描述变更要重审（见 {@link Product#editByMerchant}），
     * 但改价与调库存是日常经营动作，每次都塞进审核队列会让开关一打开商城就无法运营。
     * 价格滥用对买家在下单前即可见，且管理员随时可以强制下架。</p>
     */
    void reprice(SkuPricing newPricing) {
        this.pricing = Objects.requireNonNull(newPricing, "pricing");
    }

    /** 设置库存绝对值。不许设成不限量由聚合根把关。 */
    void changeStock(Integer newStock) {
        this.stockQuantity = requireNonNegativeStock(requireStockWithinLimit(newStock));
    }

    /**
     * 改描述性字段。不涉及价格与库存。
     *
     * <p>规格图走这里而不是单设 {@code changeImage}：它与名称、编码一样是
     * 「这个规格长什么样」的描述，改它不触发任何状态变化——多一个意图方法
     * 只是多一个入口，没有多一条规则。</p>
     */
    void describe(String newSkuCode, String newDisplayName, String newImageUrl, int newPosition) {
        this.skuCode = normalizeCode(newSkuCode);
        this.displayName = requireDisplayName(newDisplayName);
        this.imageUrl = optionalImage(newImageUrl);
        this.position = newPosition;
    }

    /** 上架/下架单条规格。整件商品的状态由聚合根管，这里只管某个规格是否还卖。 */
    void changeActive(boolean newActive) {
        this.active = newActive;
    }

    /** 库存是否不限量。 */
    public boolean isUnlimitedStock() {
        return stockQuantity == null;
    }

    /** 当前是否还能卖出 {@code quantity} 件。 */
    public boolean canFulfill(int quantity) {
        if (quantity <= 0) return false;
        if (!active) return false;
        return isUnlimitedStock() || stockQuantity >= quantity;
    }

    private static Integer requireNonNegativeStock(Integer value) {
        if (value != null && value < 0) {
            throw new BusinessException(400, "commerce.product.stock_negative", "库存不能为负");
        }
        return value;
    }

    /** 只在新建与调库存时校验上限：从库里读出来的数量只还原事实。 */
    private static Integer requireStockWithinLimit(Integer value) {
        if (value != null && value > MAX_STOCK_QUANTITY) {
            throw new BusinessException(400, "commerce.product.stock_too_large",
                    "库存不能超过 " + MAX_STOCK_QUANTITY);
        }
        return value;
    }

    private static String normalizeCode(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > SKU_CODE_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.sku_code_too_long", "SKU 编码过长");
        }
        return trimmed;
    }

    private static String requireDisplayName(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, "commerce.product.sku_name_required", "规格名称不能为空");
        }
        if (trimmed.length() > DISPLAY_NAME_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.sku_name_too_long", "规格名称过长");
        }
        return trimmed;
    }

    /** 规格图可空：单规格或纯文字规格不该被迫传图。空白归一成 null，与 coverUrl 同一套。 */
    private static String optionalImage(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > IMAGE_URL_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.sku_image_too_long", "规格图地址过长");
        }
        return trimmed;
    }

    public long id() {
        return id;
    }

    public String skuCode() {
        return skuCode;
    }

    public String displayName() {
        return displayName;
    }

    /** 规格图地址，可空。 */
    public String imageUrl() {
        return imageUrl;
    }

    public SkuPricing pricing() {
        return pricing;
    }

    public Integer stockQuantity() {
        return stockQuantity;
    }

    public int position() {
        return position;
    }

    public boolean isActive() {
        return active;
    }
}
