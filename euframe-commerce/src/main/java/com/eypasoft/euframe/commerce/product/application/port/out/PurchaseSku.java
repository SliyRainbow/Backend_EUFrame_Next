package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;

/** 购物车和下单所需的购买投影，不加载商品正文、全部规格或完整媒体集合。 */
public record PurchaseSku(long productId, long merchantId, ProductStatus status, String title,
                          String coverUrl, String snapshotImage, ProductSku sku) { }
