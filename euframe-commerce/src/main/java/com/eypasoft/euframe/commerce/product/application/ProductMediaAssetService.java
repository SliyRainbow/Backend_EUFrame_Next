package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductMediaAssetPort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 校验商品封面、图册及规格图的地址安全性与站内媒体资产归属，并在同一事务内同步资产引用。
 */
@Component
public class ProductMediaAssetService {

    private static final Pattern SITE_MEDIA_ASSET =
            Pattern.compile("^/api/content/media-assets/([1-9][0-9]{0,18})/content$");

    private final ProductImageAccessPort access;
    private final ProductMediaAssetPort mediaAssets;

    public ProductMediaAssetService(ProductImageAccessPort access, ProductMediaAssetPort mediaAssets) {
        this.access = access;
        this.mediaAssets = mediaAssets;
    }

    static ProductMediaAssetService noop() {
        return new ProductMediaAssetService((actorId, assetIds, retainedAssetIds) -> { }, (productId, assetIds) -> { });
    }

    PreparedMedia prepare(long actorId,
                          ProductListing listing,
                          ProductMedia media,
                          Collection<String> skuImageUrls,
                          Product previous) {
        Set<Long> referenced = collectAssetIds(listing, media, skuImageUrls, true);
        Set<Long> retained = previous == null
                ? Set.of()
                : collectAssetIds(previous.listing(), previous.media(),
                        previous.skus().stream().map(ProductSku::imageUrl).toList(), false);
        access.requireUsable(actorId, referenced, retained);
        return new PreparedMedia(Set.copyOf(referenced));
    }

    void sync(long productId, PreparedMedia prepared) {
        mediaAssets.replace(productId, prepared.assetIds());
    }

    private static Set<Long> collectAssetIds(ProductListing listing,
                                             ProductMedia media,
                                             Collection<String> skuImageUrls,
                                             boolean enforceSafeUrl) {
        Set<Long> ids = new LinkedHashSet<>();
        if (listing != null) {
            extractAssetId(listing.coverUrl(), enforceSafeUrl, ids);
        }
        if (media != null) {
            for (String url : media.imageUrls()) {
                extractAssetId(url, enforceSafeUrl, ids);
            }
        }
        if (skuImageUrls != null) {
            for (String url : skuImageUrls) {
                extractAssetId(url, enforceSafeUrl, ids);
            }
        }
        return ids;
    }

    private static void extractAssetId(String rawUrl, boolean enforceSafeUrl, Set<Long> target) {
        if (rawUrl == null) return;
        String url = rawUrl.strip();
        if (url.isEmpty()) return;
        if (enforceSafeUrl && !isSafeImageUrl(url)) {
            throw new BusinessException(400, "commerce.product.invalid_image_url", "商品图片地址格式无效");
        }
        Matcher matcher = SITE_MEDIA_ASSET.matcher(url);
        if (!matcher.matches()) return;
        try {
            target.add(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException invalid) {
            if (enforceSafeUrl) {
                throw new BusinessException(400, "commerce.product.invalid_image_url", "商品图片地址格式无效");
            }
        }
    }

    private static boolean isSafeImageUrl(String url) {
        for (int i = 0; i < url.length(); i++) {
            if (Character.isISOControl(url.charAt(i))) return false;
        }
        String lowered = url.toLowerCase(Locale.ROOT);
        if (lowered.startsWith("javascript:") || lowered.startsWith("data:") || lowered.startsWith("vbscript:")) {
            return false;
        }
        return url.startsWith("/") || lowered.startsWith("https://") || lowered.startsWith("http://");
    }

    record PreparedMedia(Set<Long> assetIds) {
    }
}
