package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryStoragePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductStoragePort;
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

/**
 * 商户商品用例编排，负责事务、归属校验及审核策略传递。
 *
 * <p>通过 {@link MerchantWorkspaceService} 核验当前用户拥有店铺，由 {@link Product} 执行业务规则。
 * 写操作要求店铺可经营；暂停经营后仍可读取本店商品。</p>
 */
@Service
public class MerchantProductService {

    private final ProductStoragePort products;
    private final MerchantWorkspaceService workspace;
    private final ProductCategoryStoragePort categories;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;
    private final ProductDescriptionService descriptions;

    @Autowired
    public MerchantProductService(ProductStoragePort products,
                                  MerchantWorkspaceService workspace,
                                  ProductCategoryStoragePort categories,
                                  RuntimeSettingsProvider runtimeSettings,
                                  ProductDescriptionService descriptions) {
        this(products, workspace, categories, runtimeSettings, descriptions, Clock.systemUTC());
    }

    MerchantProductService(ProductStoragePort products,
                           MerchantWorkspaceService workspace,
                           ProductCategoryStoragePort categories,
                           RuntimeSettingsProvider runtimeSettings,
                           ProductDescriptionService descriptions,
                           Clock clock) {
        this.products = products;
        this.workspace = workspace;
        this.categories = categories;
        this.runtimeSettings = runtimeSettings;
        this.clock = clock;
        this.descriptions = descriptions;
    }

    /** 新建草稿。商品归属由调用者的店铺决定，不接受前端传入 merchantId。 */
    @Transactional
    public ProductView createDraft(long actorUserId, ProductListing listing, ProductMedia media) {
        Merchant merchant = workspace.requireActiveMerchant(actorUserId);
        requireUsableCategory(listing.categoryId());
        var prepared = descriptions.prepare(actorUserId, listing, null);
        Product saved = products.save(Product.draft(merchant.id(), prepared.listing(), media));
        descriptions.sync(saved.id(), prepared);
        return ProductViews.of(saved);
    }

    /** 商户改商品描述。在售商品改完会按开关退回审核队列。 */
    @Transactional
    public ProductView editListing(long productId, long actorUserId, ProductListing listing, ProductMedia media) {
        Product product = loadForEdit(productId, actorUserId);
        requireUsableCategory(listing.categoryId());
        var prepared = descriptions.prepare(actorUserId, listing, product.listing());
        product.editByMerchant(prepared.listing(), media, runtimeSettings.requireProductReview());
        Product saved = products.save(product);
        descriptions.sync(saved.id(), prepared);
        return ProductViews.of(saved);
    }

    /**
     * 发起上架。
     *
     * <p>落到 IN_REVIEW 还是直接 LISTED，唯一取决于 {@code mall_policy.requireProductReview}。
     * 这是整条链路上唯一读这个开关的地方之一（另一处是 {@link #editListing}）——
     * 管理员侧的任何方法都不读它。</p>
     */
    @Transactional
    public ProductView submitForListing(long productId, long actorUserId) {
        Product product = loadForEdit(productId, actorUserId);
        product.submitForListing(runtimeSettings.requireProductReview(), clock.instant());
        return ProductViews.of(products.save(product));
    }

    /** 商户自行下架。可自行重新上架，与管理员的强制下架不同。 */
    @Transactional
    public ProductView delist(long productId, long actorUserId) {
        Product product = loadForEdit(productId, actorUserId);
        product.delistByMerchant();
        return ProductViews.of(products.save(product));
    }

    /**
     * 新增或修改一条规格。
     *
     * <p>合成一个方法而不是拆成"改名/改价/改库存"三个：商户后台就是一张表单，
     * 拆开会让前端为了保存一次改动发三个请求，还得自己处理部分成功。</p>
     */
    @Transactional
    public ProductView saveSku(long productId, long actorUserId, SkuCommand command) {
        Product product = loadForEdit(productId, actorUserId);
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
        return ProductViews.of(products.save(product));
    }

    /** 启用/停用一条规格。 */
    @Transactional
    public ProductView changeSkuActive(long productId, long actorUserId, long skuId, boolean active) {
        Product product = loadForEdit(productId, actorUserId);
        product.changeSkuActive(skuId, active);
        return ProductViews.of(products.save(product));
    }

    /** 删除一条规格。 */
    @Transactional
    public ProductView removeSku(long productId, long actorUserId, long skuId) {
        Product product = loadForEdit(productId, actorUserId);
        product.removeSku(skuId);
        return ProductViews.of(products.save(product));
    }

    /** 商户后台的"我的商品"。 */
    @Transactional(readOnly = true)
    public PageResult<ProductView> listMine(long actorUserId, ProductStatus status, PageWindow window) {
        return products.findByMerchant(workspace.requireMerchant(actorUserId).id(), status, window)
                .map(ProductViews::of);
    }

    /** 商户查看自家某件商品。 */
    @Transactional(readOnly = true)
    public ProductView getMine(long productId, long actorUserId) {
        return ProductViews.of(loadOwned(productId, workspace.requireMerchant(actorUserId)));
    }

    /** 取出要改动的商品：店铺得在营业，商品得是这家店的。 */
    private Product loadForEdit(long productId, long actorUserId) {
        return loadOwned(productId, workspace.requireActiveMerchant(actorUserId));
    }

    /**
     * 取出商品并确认它属于这家店。
     *
     * <p>不存在与无权访问都返回 404 而不是 403：返回 403 等于告诉外部
     * "这个 id 确实存在，只是不属于你"，那是一条可以用来枚举他人商品的信息通道。</p>
     */
    private Product loadOwned(long productId, Merchant merchant) {
        Product product = products.findById(productId).orElseThrow(this::productNotFound);
        if (product.merchantId() != merchant.id()) {
            throw productNotFound();
        }
        return product;
    }

    /**
     * 分类必须存在且启用中。不在这里拦的话，填错的 categoryId 要到落库时才撞外键，
     * 商户看到的就是一个莫名其妙的 500；停用的分类则连外键都拦不住。
     */
    private void requireUsableCategory(Long categoryId) {
        if (categoryId == null) return;
        boolean usable = categories.findById(categoryId)
                .map(ProductCategory::active)
                .orElse(false);
        if (!usable) {
            throw new BusinessException(400, "commerce.product.invalid_category", "商品分类不存在或已停用");
        }
    }

    private BusinessException productNotFound() {
        return new BusinessException(404, "commerce.product.not_found", "商品不存在");
    }

    /**
     * 一条规格的完整表单。
     *
     * @param skuId         为 null 表示新增
     * @param stockQuantity 库存数量，必填
     * @param imageUrl      规格图，可空
     */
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
}
