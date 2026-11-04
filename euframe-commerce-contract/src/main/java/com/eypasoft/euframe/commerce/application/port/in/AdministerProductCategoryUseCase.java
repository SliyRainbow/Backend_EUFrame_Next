package com.eypasoft.euframe.commerce.application.port.in;

import java.util.List;

/**
 * 管理后台维护商品分类的入站端口。
 *
 * <p>放在契约模块，让 admin（BFF）不必依赖 commerce 的实现。</p>
 *
 * <p>操作人身份不出现在任何方法签名里：分类的增删改不留操作人痕迹（表上也没有这类列），
 * 是否具备管理员权限由 Web 层的方法级鉴权把关，用例因此可以脱离 Web 上下文被测试。</p>
 */
public interface AdministerProductCategoryUseCase {

    /**
     * 全量分类（含停用），按 position、id 排序。
     *
     * <p>不分页：分类是运营级小数据，后台要的就是一整棵树。</p>
     */
    List<ProductCategoryView> listAll();

    /**
     * 新建分类。新建即启用。
     *
     * <p>slug 全站唯一；{@code parentId} 非空时，父分类必须存在、是顶层且启用中——
     * 层级只到两级，挂到停用的分类下等于建一个店面够不着的分类。</p>
     */
    ProductCategoryView create(String slug, String displayName, String description,
                               Long parentId, int position);

    /** 修改分类的描述性字段、排序与挂载点。slug 与父分类的规则同 {@link #create}。 */
    ProductCategoryView update(long id, String slug, String displayName, String description,
                               Long parentId, int position);

    /**
     * 启用/停用。
     *
     * <p>停用一个还有启用中子分类的分类会被拒绝：父分类一停用，子分类在店面就成了
     * 「挂着但够不着」，运营必须先显式处理它们。启用没有额外限制。</p>
     */
    ProductCategoryView changeActive(long id, boolean active);

    /**
     * 删除分类。
     *
     * <p>还有子分类（不论启停）时拒绝——删掉父分类不该静默带走整棵子树。
     * 分类下的商品不跟着消失：外键 ON DELETE SET NULL 让它们落回未分类。</p>
     */
    void delete(long id);
}
