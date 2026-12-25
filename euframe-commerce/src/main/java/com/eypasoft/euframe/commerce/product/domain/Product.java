package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 商品与规格的聚合，集中校验内容、价格、库存及上架状态。
 *
 * <p>上架须存在可售规格。商户提交时按审核开关进入 {@link ProductStatus#IN_REVIEW} 或
 * {@link ProductStatus#LISTED}；管理员的 {@link #suspend} 和 {@link #editByAdmin} 不受该开关限制。</p>
 *
 * <p>领域规则返回业务错误，数据库约束保护持久化不变量。</p>
 */
public final class Product {

    /** 单件商品允许配置的最大规格数量。 */
    public static final int MAX_SKUS = 50;

    /** 未持久化新商品的主键占位值。 */
    public static final long UNSAVED_ID = 0L;

    private final long id;
    private final long merchantId;

    private ProductListing listing;
    private ProductMedia media;
    private ProductStatus status;
    private Long reviewerUserId;
    private String reviewNote;
    private Instant reviewedAt;
    private Instant listedAt;
    private final List<ProductSku> skus;

    private Product(long id, long merchantId, ProductListing listing, ProductMedia media,
                    ProductStatus status, Long reviewerUserId,
                    String reviewNote, Instant reviewedAt, Instant listedAt, List<ProductSku> skus) {
        this.id = id;
        this.merchantId = merchantId;
        this.listing = Objects.requireNonNull(listing, "listing");
        // 允许传 null：图册与参数是后补的能力，历史调用方与草稿都可能没有。
        this.media = media == null ? ProductMedia.empty() : media;
        this.status = Objects.requireNonNull(status, "status");
        this.reviewerUserId = reviewerUserId;
        this.reviewNote = reviewNote;
        this.reviewedAt = reviewedAt;
        this.listedAt = listedAt;
        this.skus = skus == null
                ? new ArrayList<>()
                : skus.stream().map(ProductSku::copy).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /** 商户新建商品。新建必然是草稿，没有别的可能。 */
    public static Product draft(long merchantId, ProductListing listing, ProductMedia media) {
        if (merchantId <= 0) throw new IllegalArgumentException("merchantId must be positive");
        return new Product(UNSAVED_ID, merchantId, listing, media,
                ProductStatus.DRAFT, null, null, null, null, List.of());
    }

    /** 从存储重建。适配器专用：不校验状态迁移，只还原既有事实。 */
    public static Product rehydrate(long id, long merchantId, ProductListing listing,
                                    ProductMedia media, ProductStatus status,
                                    Long reviewerUserId, String reviewNote, Instant reviewedAt,
                                    Instant listedAt, List<ProductSku> skus) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated product needs a persisted id");
        return new Product(id, merchantId, listing, media, status,
                reviewerUserId, reviewNote, reviewedAt, listedAt, skus);
    }

    // ------------------------------------------------------------------
    // 商户侧
    // ------------------------------------------------------------------

    /**
     * 商户改商品描述。
     *
     * @param reviewRequired 站点当前是否要求上架审核
     *
     * <p>改动已在售商品的描述会把它退回审核队列（开关打开时）——否则"先上架无害内容、
     * 过审后再改成别的"就是一条绕过审核的通路。改价与调库存不走这里，见
     * {@link #repriceSku}／{@link #restockSku}。</p>
     */
    public void editByMerchant(ProductListing newListing, ProductMedia newMedia, boolean reviewRequired) {
        requireMerchantEditable();
        this.listing = Objects.requireNonNull(newListing, "listing");
        this.media = newMedia == null ? ProductMedia.empty() : newMedia;
        if (status == ProductStatus.LISTED && reviewRequired) {
            this.status = ProductStatus.IN_REVIEW;
            clearReview();
        }
    }

    /**
     * 商户发起上架。
     *
     * @param reviewRequired 站点当前是否要求上架审核
     * @param now            上架时间；仅在直接上架时写入
     */
    public void submitForListing(boolean reviewRequired, Instant now) {
        if (!status.merchantMayList()) {
            throw new BusinessException(409, "commerce.product.not_listable",
                    "当前状态的商品不能由商户上架");
        }
        requireSellable();
        clearReview();
        if (reviewRequired) {
            this.status = ProductStatus.IN_REVIEW;
        } else {
            markListed(now);
        }
    }

    /** 商户自行下架。可以自行再上架，与平台处置的 SUSPENDED 不同。 */
    public void delistByMerchant() {
        if (status != ProductStatus.LISTED) {
            throw new BusinessException(409, "commerce.product.not_listed", "只有在售商品可以下架");
        }
        this.status = ProductStatus.DELISTED;
    }

    /**
     * 校验当前商品状态是否允许商户执行删除。
     *
     * <p>在售商品须先下架，待审商品须等待审核结论，已被平台强制下架的商品须保留违规处置记录。</p>
     */
    public void requireMerchantDeletable() {
        if (status == ProductStatus.LISTED) {
            throw new BusinessException(409, "commerce.product.delete_listed_forbidden",
                    "在售商品不可直接删除，请先执行下架");
        }
        if (status == ProductStatus.IN_REVIEW) {
            throw new BusinessException(409, "commerce.product.delete_in_review_forbidden",
                    "审核中的商品不可删除，请等待审核结果");
        }
        if (status == ProductStatus.SUSPENDED) {
            throw new BusinessException(409, "commerce.product.delete_suspended_forbidden",
                    "已被平台强制下架的商品不可删除，请联系管理员");
        }
        if (!status.merchantMayDelete()) {
            throw new BusinessException(409, "commerce.product.not_deletable", "当前状态的商品不可删除");
        }
    }

    // ------------------------------------------------------------------
    // 规格
    // ------------------------------------------------------------------

    /** 新增规格；实物商品须显式指定库存上限并校验编码唯一性。 */
    public void addSku(ProductSku sku) {
        requireMerchantEditable();
        if (skus.size() >= MAX_SKUS) {
            throw new BusinessException(400, "commerce.product.too_many_skus",
                    "单件商品最多配置 " + MAX_SKUS + " 条规格");
        }
        if (sku.isUnlimitedStock()) throw stockRequired();
        sku.pricing().requireWithinLimits();
        requireUniqueSkuCode(sku.skuCode(), UNSAVED_ID);
        skus.add(sku);
    }

    /** 修改规格的编码、名称、规格图与排序位置。 */
    public void describeSku(long skuId, String skuCode, String displayName, String imageUrl, int position) {
        requireMerchantEditable();
        ProductSku target = requireSku(skuId);
        String normalizedCode = skuCode == null || skuCode.strip().isEmpty() ? null : skuCode.strip();
        requireUniqueSkuCode(normalizedCode, skuId);
        target.describe(skuCode, displayName, imageUrl, position);
    }

    /** 在售商品发生规格展示文本或图片变更时，按站点审核策略退回待审队列。 */
    public void requireReReviewIfListed(boolean reviewRequired) {
        if (status == ProductStatus.LISTED && reviewRequired) {
            this.status = ProductStatus.IN_REVIEW;
            clearReview();
        }
    }

    private void requireUniqueSkuCode(String candidateCode, long currentSkuId) {
        if (candidateCode == null) return;
        for (ProductSku existing : skus) {
            if (existing.id() != currentSkuId && candidateCode.equals(existing.skuCode())) {
                throw new BusinessException(400, "commerce.product.duplicate_sku_code",
                        "同一商品下的规格编码不能重复：" + candidateCode);
            }
        }
    }

    /** 改价。刻意不触发重新审核，理由见 {@link ProductSku#reprice}。 */
    public void repriceSku(long skuId, SkuPricing pricing) {
        ProductSku sku = requireSku(skuId);
        pricing.requireWithinLimits();
        sku.reprice(pricing);
    }

    /** 调库存。同样不触发重新审核——否则补货一次就要重审一次。 */
    public void restockSku(long skuId, Integer stockQuantity) {
        ProductSku sku = requireSku(skuId);
        if (stockQuantity == null) throw stockRequired();
        sku.changeStock(stockQuantity);
    }

    /** 启用/停用单条规格。停用最后一条在售规格会让商品无从下单，因此在售时禁止。 */
    public void changeSkuActive(long skuId, boolean active) {
        ProductSku sku = requireSku(skuId);
        if (!active && status.isPurchasable() && activeSkuCount() <= 1) {
            throw new BusinessException(409, "commerce.product.last_active_sku",
                    "在售商品至少要保留一条可购买的规格");
        }
        sku.changeActive(active);
    }

    /** 移除规格。同样不允许把在售商品掏空。 */
    public void removeSku(long skuId) {
        requireMerchantEditable();
        ProductSku sku = requireSku(skuId);
        if (status.isPurchasable() && sku.isActive() && activeSkuCount() <= 1) {
            throw new BusinessException(409, "commerce.product.last_active_sku",
                    "在售商品至少要保留一条可购买的规格");
        }
        skus.remove(sku);
    }

    /**
     * 以整体对齐语义批量同步商品规格列表。
     *
     * <p>携带 {@code skuId} 的条目原地更新既有规格以保持购物车及历史订单引用连续；
     * {@code skuId} 为 {@code null} 的条目创建新规格；未包含在目标列表中的既有规格被移除。</p>
     *
     * @param specifications 按期望展示顺序排列的目标规格列表
     */
    public void replaceSkus(List<SkuSpecification> specifications) {
        requireMerchantEditable();
        List<SkuSpecification> desired = specifications == null ? List.of() : specifications;
        if (desired.size() > MAX_SKUS) {
            throw new BusinessException(400, "commerce.product.too_many_skus",
                    "单件商品最多配置 " + MAX_SKUS + " 条规格");
        }
        java.util.Set<String> seenCodes = new java.util.HashSet<>();
        java.util.Set<Long> seenIds = new java.util.HashSet<>();
        List<ProductSku> updated = new ArrayList<>(desired.size());
        for (int index = 0; index < desired.size(); index++) {
            SkuSpecification spec = Objects.requireNonNull(desired.get(index), "skuSpecification");
            spec.pricing().requireWithinLimits();
            if (spec.stockQuantity() == null) {
                throw stockRequired();
            }
            ProductSku resolved;
            if (spec.skuId() == null) {
                resolved = ProductSku.create(spec.skuCode(), spec.displayName(), spec.pricing(),
                        spec.stockQuantity(), index, spec.imageUrl());
                resolved.changeActive(spec.active());
            } else {
                if (!seenIds.add(spec.skuId())) {
                    throw new BusinessException(400, "commerce.product.duplicate_sku_id", "规格列表中存在重复的规格标识");
                }
                resolved = requireSku(spec.skuId());
                resolved.describe(spec.skuCode(), spec.displayName(), spec.imageUrl(), index);
                resolved.reprice(spec.pricing());
                resolved.changeStock(spec.stockQuantity());
                resolved.changeActive(spec.active());
            }
            if (resolved.skuCode() != null && !seenCodes.add(resolved.skuCode())) {
                throw new BusinessException(400, "commerce.product.duplicate_sku_code",
                        "同一商品下的规格编码不能重复：" + resolved.skuCode());
            }
            updated.add(resolved);
        }
        if (status.isPurchasable() && updated.stream().noneMatch(ProductSku::isActive)) {
            throw new BusinessException(409, "commerce.product.last_active_sku",
                    "在售商品至少要保留一条可购买的规格");
        }
        skus.clear();
        skus.addAll(updated);
    }

    /** 整体同步规格时的目标规格定义。 */
    public record SkuSpecification(
            Long skuId,
            String skuCode,
            String displayName,
            SkuPricing pricing,
            Integer stockQuantity,
            String imageUrl,
            boolean active
    ) {
    }

    // ------------------------------------------------------------------
    // 管理员侧：无论审核开关如何，以下方法恒可用
    // ------------------------------------------------------------------

    /** 审核通过，正式上架。 */
    public void approve(long reviewerUserId, String note, Instant now) {
        if (!status.awaitsReview()) {
            throw new BusinessException(409, "commerce.product.not_in_review", "该商品不在待审状态");
        }
        requireSellable();
        recordDecision(reviewerUserId, note, now);
        markListed(now);
    }

    /** 审核驳回。必须说明理由——商户拿不到理由就只能反复盲目重交。 */
    public void reject(long reviewerUserId, String reason, Instant now) {
        if (!status.awaitsReview()) {
            throw new BusinessException(409, "commerce.product.not_in_review", "该商品不在待审状态");
        }
        this.status = ProductStatus.REJECTED;
        recordDecision(reviewerUserId, requireReason(reason), now);
    }

    /**
     * 平台强制下架。可从任何非 SUSPENDED 状态发起，与审核开关无关——
     * 管理员的处置能力不因运营关掉审核而丧失。
     */
    public void suspend(long adminUserId, String reason, Instant now) {
        if (status == ProductStatus.SUSPENDED) {
            throw new BusinessException(409, "commerce.product.already_suspended", "该商品已被下架");
        }
        this.status = ProductStatus.SUSPENDED;
        recordDecision(adminUserId, requireReason(reason), now);
    }

    /**
     * 解除平台处置，退回商户草稿。
     *
     * <p>刻意不直接恢复成 LISTED：处置期间商品可能已被商户改动或早已不适合在售，
     * 由商户重新提交、按当时的开关再走一次流程，比平台替他决定"现在可以卖了"更稳妥。</p>
     */
    public void reinstate(long adminUserId, String note, Instant now) {
        if (status != ProductStatus.SUSPENDED) {
            throw new BusinessException(409, "commerce.product.not_suspended", "该商品未被平台下架");
        }
        this.status = ProductStatus.DRAFT;
        recordDecision(adminUserId, note, now);
    }

    /**
     * 管理员修改商品描述，保留商品状态且不触发商户提交审核。
     *
     * <p>图册和参数不属于此入口的修改范围；违规内容可通过 {@link #suspend} 处置并记录。</p>
     */
    public void editByAdmin(ProductListing newListing) {
        this.listing = Objects.requireNonNull(newListing, "listing");
    }

    // ------------------------------------------------------------------

    /** 当前是否可被买家下单。 */
    public boolean isPurchasable() {
        return status.isPurchasable() && activeSkuCount() > 0;
    }

    private void markListed(Instant now) {
        this.status = ProductStatus.LISTED;
        // 每次上架都刷新：这一列的含义是"最近一次开始在售的时间"，
        // 店面按上新排序要的是这个，而不是历史上第一次。
        this.listedAt = Objects.requireNonNull(now, "now");
    }

    /** 商户可编辑的状态：在售商品也可改，但改完会按开关退回审核。 */
    private void requireMerchantEditable() {
        if (status == ProductStatus.SUSPENDED) {
            throw new BusinessException(409, "commerce.product.suspended_not_editable",
                    "已被平台下架的商品不能修改，请先联系管理员");
        }
        if (status == ProductStatus.IN_REVIEW) {
            throw new BusinessException(409, "commerce.product.in_review_not_editable",
                    "审核中的商品不能修改，请先撤回或等待审核结果");
        }
    }

    /** 上架前必须真的有东西可卖。 */
    private void requireSellable() {
        if (activeSkuCount() == 0) {
            throw new BusinessException(400, "commerce.product.no_active_sku",
                    "上架前至少需要一条可购买的规格");
        }
    }

    private static BusinessException stockRequired() {
        return new BusinessException(400, "commerce.product.unlimited_stock_forbidden", "请设置库存数量");
    }

    private int activeSkuCount() {
        return (int) skus.stream().filter(ProductSku::isActive).count();
    }

    private ProductSku requireSku(long skuId) {
        return skus.stream().filter(s -> s.id() == skuId).findFirst()
                .orElseThrow(() -> new BusinessException(404, "commerce.product.sku_not_found", "规格不存在"));
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(400, "commerce.product.reason_required", "处置商品时必须填写理由");
        }
        return reason;
    }

    private void recordDecision(long actorUserId, String note, Instant now) {
        if (actorUserId <= 0) throw new IllegalArgumentException("actorUserId must be positive");
        this.reviewerUserId = actorUserId;
        this.reviewNote = note == null || note.isBlank() ? null : note.strip();
        this.reviewedAt = Objects.requireNonNull(now, "now");
    }

    /** 商户重新提交时清掉上一轮结论，免得驳回理由跟着新一轮申请一起展示。 */
    private void clearReview() {
        this.reviewerUserId = null;
        this.reviewNote = null;
        this.reviewedAt = null;
    }

    public long id() {
        return id;
    }

    public long merchantId() {
        return merchantId;
    }

    public ProductMedia media() {
        return media;
    }

    public ProductListing listing() {
        return listing;
    }

    public ProductStatus status() {
        return status;
    }

    public Long reviewerUserId() {
        return reviewerUserId;
    }

    public String reviewNote() {
        return reviewNote;
    }

    public Instant reviewedAt() {
        return reviewedAt;
    }

    public Instant listedAt() {
        return listedAt;
    }

    /** 只读视图：规格的增删改一律经由聚合根的意图方法，不允许外部直接改这个列表。 */
    public List<ProductSku> skus() {
        return Collections.unmodifiableList(skus);
    }
}
