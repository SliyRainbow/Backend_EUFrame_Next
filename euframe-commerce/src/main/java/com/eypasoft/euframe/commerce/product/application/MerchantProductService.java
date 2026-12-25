package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductTransactionGuardPort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

/**
 * 商户商品应用服务，负责事务边界、店铺归属鉴权、媒体资产校验及上架审核策略编排。
 *
 * <p>写操作要求当前商户处于正常营业状态；暂停经营期间商户仍可只读查询本店商品。</p>
 */
@Service
public class MerchantProductService {

    private final ProductPersistencePort products;
    private final MerchantWorkspaceService workspace;
    private final ProductCategoryPersistencePort categories;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;
    private final ProductDescriptionService descriptions;
    private final ProductMediaAssetService mediaAssets;
    private final ProductTransactionGuardPort transactionGuard;

    @Autowired
    public MerchantProductService(ProductPersistencePort products,
                                  MerchantWorkspaceService workspace,
                                  ProductCategoryPersistencePort categories,
                                  RuntimeSettingsProvider runtimeSettings,
                                  ProductDescriptionService descriptions,
                                  ProductMediaAssetService mediaAssets,
                                  ProductTransactionGuardPort transactionGuard) {
        this(products, workspace, categories, runtimeSettings, descriptions, mediaAssets,
                transactionGuard, Clock.systemUTC());
    }

    MerchantProductService(ProductPersistencePort products,
                           MerchantWorkspaceService workspace,
                           ProductCategoryPersistencePort categories,
                           RuntimeSettingsProvider runtimeSettings,
                           ProductDescriptionService descriptions) {
        this(products, workspace, categories, runtimeSettings, descriptions, Clock.systemUTC());
    }

    MerchantProductService(ProductPersistencePort products,
                           MerchantWorkspaceService workspace,
                           ProductCategoryPersistencePort categories,
                           RuntimeSettingsProvider runtimeSettings,
                           ProductDescriptionService descriptions,
                           Clock clock) {
        this(products, workspace, categories, runtimeSettings, descriptions,
                ProductMediaAssetService.noop(), productId -> false, clock);
    }

    MerchantProductService(ProductPersistencePort products,
                           MerchantWorkspaceService workspace,
                           ProductCategoryPersistencePort categories,
                           RuntimeSettingsProvider runtimeSettings,
                           ProductDescriptionService descriptions,
                           ProductMediaAssetService mediaAssets,
                           ProductTransactionGuardPort transactionGuard,
                           Clock clock) {
        this.products = products;
        this.workspace = workspace;
        this.categories = categories;
        this.runtimeSettings = runtimeSettings;
        this.clock = clock;
        this.descriptions = descriptions;
        this.mediaAssets = mediaAssets;
        this.transactionGuard = transactionGuard;
    }

    /** 新建商品草稿。商品归属由当前登录用户的店铺身份决定。 */
    @Transactional
    public ProductView createDraft(long actorUserId, ProductListing listing, ProductMedia media) {
        Merchant merchant = workspace.requireActiveMerchant(actorUserId);
        ProductMedia normalizedMedia = media == null ? ProductMedia.empty() : media;
        ProductListing normalizedListing = withFallbackCover(listing, normalizedMedia);
        requireUsableCategory(normalizedListing.categoryId());
        var prepared = descriptions.prepare(actorUserId, normalizedListing, null);
        var preparedMedia = mediaAssets.prepare(actorUserId, prepared.listing(), normalizedMedia, List.of(), null);
        Product saved = products.save(Product.draft(merchant.id(), prepared.listing(), normalizedMedia));
        descriptions.sync(saved.id(), prepared);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    /** 更新商品图文描述与图册参数；在售商品修改图文后按站点审核开关决定是否退回待审队列。 */
    @Transactional
    public ProductView editListing(long productId, long actorUserId, ProductListing listing, ProductMedia media) {
        Product product = loadForEdit(productId, actorUserId);
        ProductMedia normalizedMedia = media == null ? ProductMedia.empty() : media;
        ProductListing normalizedListing = withFallbackCover(listing, normalizedMedia);
        requireUsableCategory(normalizedListing.categoryId());
        var prepared = descriptions.prepare(actorUserId, normalizedListing, product.listing());
        var preparedMedia = mediaAssets.prepare(
                actorUserId,
                prepared.listing(),
                normalizedMedia,
                product.skus().stream().map(ProductSku::imageUrl).toList(),
                product);
        product.editByMerchant(prepared.listing(), normalizedMedia, runtimeSettings.requireProductReview());
        Product saved = products.save(product);
        descriptions.sync(saved.id(), prepared);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    /**
     * 一体化创建商品工作台：在同一事务内创建商品图文、同步全部规格，并按调用方意图保存为草稿或直接提交上架。
     */
    @Transactional
    public ProductView createWorkspace(long actorUserId,
                                       ProductListing listing,
                                       ProductMedia media,
                                       List<WorkspaceSkuCommand> skus,
                                       boolean submit) {
        Merchant merchant = workspace.requireActiveMerchant(actorUserId);
        ProductMedia normalizedMedia = media == null ? ProductMedia.empty() : media;
        ProductListing normalizedListing = withFallbackCover(listing, normalizedMedia);
        requireUsableCategory(normalizedListing.categoryId());
        List<WorkspaceSkuCommand> desiredSkus = skus == null ? List.of() : skus;
        var prepared = descriptions.prepare(actorUserId, normalizedListing, null);
        var preparedMedia = mediaAssets.prepare(
                actorUserId,
                prepared.listing(),
                normalizedMedia,
                desiredSkus.stream().map(WorkspaceSkuCommand::imageUrl).toList(),
                null);
        Product draft = Product.draft(merchant.id(), prepared.listing(), normalizedMedia);
        draft.replaceSkus(toSpecifications(desiredSkus));
        if (submit) {
            draft.submitForListing(runtimeSettings.requireProductReview(), clock.instant());
        }
        Product saved = products.save(draft);
        descriptions.sync(saved.id(), prepared);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    /**
     * 一体化更新商品工作台：在同一事务内同步商品图文、规格集合及可选上架动作。
     *
     * <p>若商品当前已在售且图文内容（标题、副标题、分类、封面、详情、图册与参数）未发生变更，
     * 仅调整规格价格与库存不会触发重新审核。</p>
     */
    @Transactional
    public ProductView updateWorkspace(long productId,
                                       long actorUserId,
                                       ProductListing listing,
                                       ProductMedia media,
                                       List<WorkspaceSkuCommand> skus,
                                       boolean submit) {
        Product product = loadForEdit(productId, actorUserId);
        ProductMedia normalizedMedia = media == null ? ProductMedia.empty() : media;
        ProductListing normalizedListing = withFallbackCover(listing, normalizedMedia);
        requireUsableCategory(normalizedListing.categoryId());
        List<WorkspaceSkuCommand> desiredSkus = skus == null ? List.of() : skus;
        var prepared = descriptions.prepare(actorUserId, normalizedListing, product.listing());
        var preparedMedia = mediaAssets.prepare(
                actorUserId,
                prepared.listing(),
                normalizedMedia,
                desiredSkus.stream().map(WorkspaceSkuCommand::imageUrl).toList(),
                product);

        List<SkuContentFingerprint> skuBefore = captureSkuContent(product);
        boolean contentChanged = !Objects.equals(prepared.listing(), product.listing())
                || !Objects.equals(normalizedMedia, product.media());
        product.replaceSkus(toSpecifications(desiredSkus));
        boolean skuContentChanged = !Objects.equals(skuBefore, captureSkuContent(product));
        if (contentChanged || product.status() != ProductStatus.LISTED) {
            product.editByMerchant(prepared.listing(), normalizedMedia, runtimeSettings.requireProductReview());
        } else if (skuContentChanged) {
            product.requireReReviewIfListed(runtimeSettings.requireProductReview());
        }
        if (submit && product.status().merchantMayList()) {
            product.submitForListing(runtimeSettings.requireProductReview(), clock.instant());
        }

        Product saved = products.save(product);
        descriptions.sync(saved.id(), prepared);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    /** 发起商品上架；根据站点审核开关进入待审或直接在售状态。 */
    @Transactional
    public ProductView submitForListing(long productId, long actorUserId) {
        Product product = loadForEdit(productId, actorUserId);
        product.submitForListing(runtimeSettings.requireProductReview(), clock.instant());
        return ProductViews.of(products.save(product));
    }

    /** 商户主动下架在售商品。 */
    @Transactional
    public ProductView delist(long productId, long actorUserId) {
        Product product = loadForEdit(productId, actorUserId);
        product.delistByMerchant();
        return ProductViews.of(products.save(product));
    }

    /**
     * 物理删除非在售商品。
     *
     * <p>要求商品处于草稿、已下架或审核驳回状态，且不存在未办结的订单或处理中的售后申请。</p>
     */
    @Transactional
    public void deleteMine(long productId, long actorUserId) {
        Product product = loadForEdit(productId, actorUserId);
        product.requireMerchantDeletable();
        if (transactionGuard.hasUnclosedTransactions(productId)) {
            throw new BusinessException(409, "commerce.product.has_open_orders",
                    "该商品存在未完结的订单或售后，请处理完毕后再删除");
        }
        products.deleteById(productId);
    }

    /** 新增或修改单条商品规格。 */
    @Transactional
    public ProductView saveSku(long productId, long actorUserId, SkuCommand command) {
        Product product = loadForEdit(productId, actorUserId);
        Product snapshotBefore = Product.rehydrate(
                product.id(), product.merchantId(), product.listing(), product.media(),
                product.status(), product.reviewerUserId(), product.reviewNote(),
                product.reviewedAt(), product.listedAt(), product.skus());
        List<SkuContentFingerprint> skuBefore = captureSkuContent(product);
        SkuPricing pricing = new SkuPricing(command.priceAmount(), command.pricePoints(), command.originalAmount());
        if (command.skuId() == null) {
            product.addSku(ProductSku.create(command.skuCode(), command.displayName(), pricing,
                    command.stockQuantity(), command.position(), command.imageUrl()));
        } else {
            long skuId = command.skuId();
            product.describeSku(skuId, command.skuCode(), command.displayName(), command.imageUrl(),
                    command.position());
            product.repriceSku(skuId, pricing);
            product.restockSku(skuId, command.stockQuantity());
        }
        if (!Objects.equals(skuBefore, captureSkuContent(product))) {
            product.requireReReviewIfListed(runtimeSettings.requireProductReview());
        }
        var preparedMedia = mediaAssets.prepare(
                actorUserId,
                product.listing(),
                product.media(),
                product.skus().stream().map(ProductSku::imageUrl).toList(),
                snapshotBefore);
        Product saved = products.save(product);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    /** 启用或停用单条规格。 */
    @Transactional
    public ProductView changeSkuActive(long productId, long actorUserId, long skuId, boolean active) {
        Product product = loadForEdit(productId, actorUserId);
        product.changeSkuActive(skuId, active);
        return ProductViews.of(products.save(product));
    }

    /** 删除单条规格。 */
    @Transactional
    public ProductView removeSku(long productId, long actorUserId, long skuId) {
        Product product = loadForEdit(productId, actorUserId);
        Product snapshotBefore = Product.rehydrate(
                product.id(), product.merchantId(), product.listing(), product.media(),
                product.status(), product.reviewerUserId(), product.reviewNote(),
                product.reviewedAt(), product.listedAt(), product.skus());
        product.removeSku(skuId);
        var preparedMedia = mediaAssets.prepare(
                actorUserId,
                product.listing(),
                product.media(),
                product.skus().stream().map(ProductSku::imageUrl).toList(),
                snapshotBefore);
        Product saved = products.save(product);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    /** 分页查询当前商户的商品列表。 */
    @Transactional(readOnly = true)
    public PageResult<ProductView> listMine(long actorUserId, ProductStatus status, PageWindow window) {
        return products.findByMerchant(workspace.requireMerchant(actorUserId).id(), status, window)
                .map(ProductViews::of);
    }

    /** 查询当前商户指定的单件商品详情。 */
    @Transactional(readOnly = true)
    public ProductView getMine(long productId, long actorUserId) {
        return ProductViews.of(loadOwned(productId, workspace.requireMerchant(actorUserId)));
    }

    private Product loadForEdit(long productId, long actorUserId) {
        return loadOwned(productId, workspace.requireActiveMerchant(actorUserId));
    }

    private Product loadOwned(long productId, Merchant merchant) {
        Product product = products.findById(productId).orElseThrow(this::productNotFound);
        if (product.merchantId() != merchant.id()) {
            throw productNotFound();
        }
        return product;
    }

    private void requireUsableCategory(Long categoryId) {
        if (categoryId == null) return;
        boolean usable = categories.findById(categoryId)
                .map(ProductCategory::active)
                .orElse(false);
        if (!usable) {
            throw new BusinessException(400, "commerce.product.invalid_category", "商品分类不存在或已停用");
        }
    }

    private static ProductListing withFallbackCover(ProductListing listing, ProductMedia media) {
        if (listing.coverUrl() != null || media == null || media.imageUrls().isEmpty()) {
            return listing;
        }
        return new ProductListing(listing.title(), listing.subtitle(), listing.description(),
                media.imageUrls().getFirst(), listing.categoryId());
    }

    private static List<Product.SkuSpecification> toSpecifications(List<WorkspaceSkuCommand> commands) {
        return commands.stream()
                .map(cmd -> new Product.SkuSpecification(
                        cmd.skuId(),
                        cmd.skuCode(),
                        cmd.displayName(),
                        new SkuPricing(cmd.priceAmount(), cmd.pricePoints(), cmd.originalAmount()),
                        cmd.stockQuantity(),
                        cmd.imageUrl(),
                        cmd.active()))
                .toList();
    }

    private static List<SkuContentFingerprint> captureSkuContent(Product product) {
        return product.skus().stream()
                .map(sku -> new SkuContentFingerprint(sku.id(), sku.skuCode(), sku.displayName(), sku.imageUrl()))
                .toList();
    }

    private record SkuContentFingerprint(long id, String skuCode, String displayName, String imageUrl) {
    }

    private BusinessException productNotFound() {
        return new BusinessException(404, "commerce.product.not_found", "商品不存在");
    }

    /** 单条规格保存命令。 */
    public record SkuCommand(
            Long skuId,
            String skuCode,
            String displayName,
            BigDecimal priceAmount,
            Long pricePoints,
            BigDecimal originalAmount,
            Integer stockQuantity,
            int position,
            String imageUrl
    ) {
    }

    /** 一体化商品工作台的规格行命令。 */
    public record WorkspaceSkuCommand(
            Long skuId,
            String skuCode,
            String displayName,
            BigDecimal priceAmount,
            Long pricePoints,
            BigDecimal originalAmount,
            Integer stockQuantity,
            String imageUrl,
            boolean active
    ) {
    }
}
