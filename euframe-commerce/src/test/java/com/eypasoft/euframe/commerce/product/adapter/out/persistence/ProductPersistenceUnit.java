package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

/**
 * 商品仓储测试用的持久化单元要扫的包。
 *
 * <p>货架查询按实体名引用店铺实体（只摆营业中的店的商品），只扫商品的包，
 * 仓储一建出来就会因为不认得 {@code MerchantEntity} 而失败。</p>
 */
final class ProductPersistenceUnit {

    static final String[] PACKAGES = {
            ProductEntity.class.getPackageName(),
            "com.eypasoft.euframe.commerce.merchant.adapter.out.persistence"
    };

    private ProductPersistenceUnit() {
    }
}
