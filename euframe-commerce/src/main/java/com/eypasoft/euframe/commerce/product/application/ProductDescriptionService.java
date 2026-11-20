package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionSanitizer;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.Set;

/** 商户与管理员共用的详情写入规则，在调用方事务内净化、校验和登记图片。 */
@Component
public class ProductDescriptionService {
    private final ProductDescriptionSanitizer sanitizer;
    private final ProductImageAccessPort access;
    private final ProductDescriptionImages images;

    public ProductDescriptionService(ProductDescriptionSanitizer sanitizer, ProductImageAccessPort access, ProductDescriptionImages images) {
        this.sanitizer = sanitizer;
        this.access = access;
        this.images = images;
    }

    Prepared prepare(long actorId, ProductListing listing, ProductListing previous) {
        if (listing.description() != null && listing.description().length() > ProductListing.DESCRIPTION_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.description_too_long", "商品详情过长");
        }
        var clean = sanitizer.sanitize(listing.description());
        Set<Long> retained = previous != null
                ? sanitizer.sanitize(previous.description()).imageAssetIds() : Set.of();
        access.requireUsable(actorId, clean.imageAssetIds(), retained);
        return new Prepared(new ProductListing(listing.title(), listing.subtitle(), clean.html(), listing.coverUrl(),
                listing.categoryId()), clean.imageAssetIds());
    }

    void sync(long productId, Prepared prepared) { images.replace(productId, prepared.imageIds()); }

    record Prepared(ProductListing listing, Set<Long> imageIds) { }
}
