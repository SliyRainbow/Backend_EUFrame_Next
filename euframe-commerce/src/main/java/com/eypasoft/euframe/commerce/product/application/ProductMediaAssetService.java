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
 * 校验商品封面、主图视频、图册及规格图的地址安全性与站内媒体资产归属，并在同一事务内同步资产引用。
 */
@Component
public class ProductMediaAssetService {

    private static final Pattern SITE_MEDIA_ASSET =
            Pattern.compile("^/api/v1/media/([1-9][0-9]{0,18})/content$");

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
        Set<Long> referencedImages = collectImageAssetIds(listing, media, skuImageUrls, true);
        Set<Long> retainedImages = previous == null
                ? Set.of()
                : collectImageAssetIds(previous.listing(), previous.media(),
                        previous.skus().stream().map(ProductSku::imageUrl).toList(), false);
        access.requireUsable(actorId, referencedImages, retainedImages);

        Set<Long> referencedVideos = collectVideoAssetIds(media, true);
        Set<Long> retainedVideos = previous == null
                ? Set.of()
                : collectVideoAssetIds(previous.media(), false);
        access.requireUsableVideos(actorId, referencedVideos, retainedVideos);

        Set<Long> allReferenced = new LinkedHashSet<>(referencedImages);
        allReferenced.addAll(referencedVideos);
        return new PreparedMedia(Set.copyOf(allReferenced));
    }

    void sync(long productId, PreparedMedia prepared) {
        mediaAssets.replace(productId, prepared.assetIds());
    }

    private static Set<Long> collectImageAssetIds(ProductListing listing,
                                                  ProductMedia media,
                                                  Collection<String> skuImageUrls,
                                                  boolean enforceSafeUrl) {
        Set<Long> ids = new LinkedHashSet<>();
        if (listing != null) {
            extractAssetId(listing.coverUrl(), enforceSafeUrl, ids,
                    "commerce.product.invalid_image_url", "商品图片地址格式无效");
        }
        if (media != null) {
            for (String url : media.imageUrls()) {
                extractAssetId(url, enforceSafeUrl, ids,
                        "commerce.product.invalid_image_url", "商品图片地址格式无效");
            }
        }
        if (skuImageUrls != null) {
            for (String url : skuImageUrls) {
                extractAssetId(url, enforceSafeUrl, ids,
                        "commerce.product.invalid_image_url", "商品图片地址格式无效");
            }
        }
        return ids;
    }

    private static Set<Long> collectVideoAssetIds(ProductMedia media, boolean enforceSafeUrl) {
        Set<Long> ids = new LinkedHashSet<>();
        if (media != null) {
            extractAssetId(media.videoUrl(), enforceSafeUrl, ids,
                    "commerce.product.invalid_video_url", "商品介绍视频地址格式无效");
        }
        return ids;
    }

    private static void extractAssetId(String rawUrl,
                                       boolean enforceSafeUrl,
                                       Set<Long> target,
                                       String invalidCode,
                                       String invalidMessage) {
        if (rawUrl == null) return;
        String url = rawUrl.strip();
        if (url.isEmpty()) return;
        if (enforceSafeUrl && !isSafeMediaUrl(url)) {
            throw new BusinessException(400, invalidCode, invalidMessage);
        }
        Matcher matcher = SITE_MEDIA_ASSET.matcher(url);
        if (!matcher.matches()) return;
        try {
            target.add(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException invalid) {
            if (enforceSafeUrl) {
                throw new BusinessException(400, invalidCode, invalidMessage);
            }
        }
    }

    private static boolean isSafeMediaUrl(String url) {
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
