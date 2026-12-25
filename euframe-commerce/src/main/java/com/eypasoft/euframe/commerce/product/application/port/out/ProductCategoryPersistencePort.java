package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.commerce.product.domain.ProductCategory;

import java.util.List;
import java.util.Optional;

/**
 * 商品分类的持久化出站端口。
 *
 * <p>签名里只出现领域类型：JPA 实体、Spring Data 的类型一旦出现在这里，
 * 应用层就又被绑回具体持久化技术（ArchUnit 的 applicationPortsMustNotLeakFrameworkAdapters 会拦）。</p>
 */
public interface ProductCategoryPersistencePort {

    /** 启用中的分类，按 position 排。停用的分类不该出现在店面筛选里。 */
    List<ProductCategory> findActive();

    /** 全量分类（含停用），按 position、id 排。后台分类管理与跨行规则判断用。 */
    List<ProductCategory> findAll();

    Optional<ProductCategory> findById(long id);

    /** slug 全站唯一，供新建/改名前的查重。 */
    Optional<ProductCategory> findBySlug(String slug);

    /** 新建或更新。返回带已落库 id 的分类。 */
    ProductCategory save(ProductCategory category);

    /**
     * 删除分类。
     *
     * <p>其下商品由 {@code fk_product_category} 的 ON DELETE SET NULL 落回未分类；
     * 子分类侧是 RESTRICT——调用方必须先确认没有子分类，否则数据库会以约束错误拒绝。</p>
     */
    void deleteById(long id);
}
