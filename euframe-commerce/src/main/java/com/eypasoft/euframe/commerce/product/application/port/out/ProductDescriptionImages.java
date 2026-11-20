package com.eypasoft.euframe.commerce.product.application.port.out;

import java.util.Set;

/** 商品正文图片的事务性引用登记，用于公开读取与资产删除保护。 */
public interface ProductDescriptionImages {
    void replace(long productId, Set<Long> assetIds);
}
