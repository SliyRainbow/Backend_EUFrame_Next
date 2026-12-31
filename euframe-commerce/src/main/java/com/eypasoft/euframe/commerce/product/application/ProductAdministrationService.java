package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.AdministerProductUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductTransactionGuardPort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;

/**
 * 商品的平台处置编排层：取出聚合、调用一次意图方法、写回。
 *
 * <p>业务规则在 {@link Product} 里，这里只负责事务边界、存储协作与视图转换。</p>
 *
 * <p><strong>本类不读 {@code requireProductReview}，这是刻意的。</strong>
 * 审核开关只影响商户提交后落到哪个状态（见 {@link MerchantProductService}）；
 * 管理员的修改、驳回、强制下架与删除能力，无论开关开还是关都必须成立。
 * 若哪天有人在这里加上一句"开关关闭时跳过"，那就是把便利开关改成了权限开关。</p>
 */
@Service
public class ProductAdministrationService implements AdministerProductUseCase {

    private final ProductPersistencePort products;
    private final Clock clock;
    private final ProductDescriptionService descriptions;
    private final ProductMediaAssetService mediaAssets;
    private final ProductTransactionGuardPort transactionGuard;

    @Autowired
    public ProductAdministrationService(ProductPersistencePort products,
                                        ProductDescriptionService descriptions,
                                        ProductMediaAssetService mediaAssets,
                                        ProductTransactionGuardPort transactionGuard) {
        this(products, descriptions, mediaAssets, transactionGuard, Clock.systemUTC());
    }

    ProductAdministrationService(ProductPersistencePort products, ProductDescriptionService descriptions) {
        this(products, descriptions, Clock.systemUTC());
    }

    ProductAdministrationService(ProductPersistencePort products, ProductDescriptionService descriptions, Clock clock) {
        this(products, descriptions, ProductMediaAssetService.noop(), productId -> false, clock);
    }

    ProductAdministrationService(ProductPersistencePort products,
                                 ProductDescriptionService descriptions,
                                 ProductMediaAssetService mediaAssets,
                                 Clock clock) {
        this(products, descriptions, mediaAssets, productId -> false, clock);
    }

    ProductAdministrationService(ProductPersistencePort products,
                                 ProductDescriptionService descriptions,
                                 ProductMediaAssetService mediaAssets,
                                 ProductTransactionGuardPort transactionGuard,
                                 Clock clock) {
        this.products = products;
        this.clock = clock;
        this.descriptions = descriptions;
        this.mediaAssets = mediaAssets;
        this.transactionGuard = transactionGuard == null ? productId -> false : transactionGuard;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ProductView> list(ProductStatus status, PageWindow window) {
        return products.findByStatus(status, window).map(ProductViews::of);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(ProductStatus status) {
        return products.countByStatus(Objects.requireNonNull(status, "status"));
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView get(long productId) {
        return ProductViews.of(load(productId));
    }

    @Override
    @Transactional
    public ProductView approve(long productId, long adminUserId, String note) {
        Product product = load(productId);
        product.approve(adminUserId, note, clock.instant());
        return ProductViews.of(products.save(product));
    }

    @Override
    @Transactional
    public ProductView reject(long productId, long adminUserId, String reason) {
        Product product = load(productId);
        product.reject(adminUserId, reason, clock.instant());
        return ProductViews.of(products.save(product));
    }

    @Override
    @Transactional
    public ProductView suspend(long productId, long adminUserId, String reason) {
        Product product = load(productId);
        product.suspend(adminUserId, reason, clock.instant());
        return ProductViews.of(products.save(product));
    }

    @Override
    @Transactional
    public ProductView reinstate(long productId, long adminUserId, String note) {
        Product product = load(productId);
        product.reinstate(adminUserId, note, clock.instant());
        return ProductViews.of(products.save(product));
    }

    @Override
    @Transactional
    public ProductView edit(long productId, long actorId, String title, String subtitle, String description,
                            String coverUrl, Long categoryId) {
        Product product = load(productId);
        var prepared = descriptions.prepare(actorId, new ProductListing(title, subtitle, description, coverUrl, categoryId), product.listing());
        var preparedMedia = mediaAssets.prepare(
                actorId,
                prepared.listing(),
                product.media(),
                product.skus().stream().map(com.eypasoft.euframe.commerce.product.domain.ProductSku::imageUrl).toList(),
                product);
        product.editByAdmin(prepared.listing());
        Product saved = products.save(product);
        descriptions.sync(saved.id(), prepared);
        mediaAssets.sync(saved.id(), preparedMedia);
        return ProductViews.of(saved);
    }

    @Override
    @Transactional
    public void delete(long productId) {
        load(productId);
        if (transactionGuard.hasUnclosedTransactions(productId)) {
            throw new BusinessException(409, "commerce.product.has_open_transactions",
                    "该商品仍有未完结的订单或售后，请先下架处理完在途交易后再删除");
        }
        products.deleteById(productId);
    }

    private Product load(long productId) {
        return products.findById(productId).orElseThrow(() ->
                new BusinessException(404, "commerce.product.not_found", "商品不存在"));
    }
}
