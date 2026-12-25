package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.AdministerProductCategoryUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ProductCategoryView;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 商品分类的后台管理编排层：取出聚合、调用一次意图方法、写回。
 *
 * <p>单行不变量（slug 格式、名称非空、长度上限）在 {@link ProductCategory} 里；
 * 这里只负责事务边界与<strong>跨行规则</strong>——slug 查重、父分类是否可用、
 * 停用/删除前子分类怎么办。这些都要看别的行，聚合自己回答不了。</p>
 *
 * <p>跨行判断一律用 {@link ProductCategoryPersistencePort#findAll()} 在内存里算，
 * 不为「有没有启用中的子分类」单加 COUNT 查询：分类是运营级小数据（全量几十行量级），
 * 端口上多一个只有一个调用方的方法，换来的只是少扫几十行——不划算。</p>
 */
@Service
public class ProductCategoryAdministrationService implements AdministerProductCategoryUseCase {

    private final ProductCategoryPersistencePort categories;

    public ProductCategoryAdministrationService(ProductCategoryPersistencePort categories) {
        this.categories = categories;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProductCategoryView> listAll() {
        return categories.findAll().stream()
                .map(ProductCategoryAdministrationService::toView)
                .toList();
    }

    @Override
    @Transactional
    public ProductCategoryView create(String slug, String displayName, String description,
                                      Long parentId, int position) {
        requireSlugAvailable(slug, null);
        requireUsableParent(parentId);
        ProductCategory category = ProductCategory.create(slug, displayName, description, parentId, position);
        return toView(categories.save(category));
    }

    @Override
    @Transactional
    public ProductCategoryView update(long id, String slug, String displayName, String description,
                                      Long parentId, int position) {
        ProductCategory category = load(id);
        // slug 没变就不查重——否则「只改个名称」的保存也要先证明自己没占用自己
        if (!category.slug().equals(slug)) {
            requireSlugAvailable(slug, id);
        }
        requireUsableParent(parentId);
        category.update(slug, displayName, description, position);
        category.moveTo(parentId);
        return toView(categories.save(category));
    }

    @Override
    @Transactional
    public ProductCategoryView changeActive(long id, boolean active) {
        ProductCategory category = load(id);
        if (!active && hasChildren(id, true)) {
            // 父分类一停用，启用中的子分类在店面就成了「挂着但够不着」——先让运营显式处理它们
            throw new BusinessException(409, "commerce.category.has_active_children",
                    "请先停用或迁移其子分类");
        }
        if (active) {
            category.activate();
        } else {
            category.deactivate();
        }
        return toView(categories.save(category));
    }

    @Override
    @Transactional
    public void delete(long id) {
        // 先确认存在再删：直接 deleteById 找不到行时 Spring Data 会抛
        // EmptyResultDataAccessException（500），而这本该是一个 404。
        load(id);
        if (hasChildren(id, false)) {
            // 数据库的 RESTRICT 也会拦，但那是约束错误（500）；这里给出可读的业务错误
            throw new BusinessException(409, "commerce.category.has_children", "请先迁移或删除其子分类");
        }
        // 分类下的商品不跟着删：fk_product_category 的 ON DELETE SET NULL 让它们落回未分类
        categories.deleteById(id);
    }

    private ProductCategory load(long id) {
        return categories.findById(id).orElseThrow(() ->
                new BusinessException(404, "commerce.category.not_found", "分类不存在"));
    }

    private void requireSlugAvailable(String slug, Long excludeId) {
        categories.findBySlug(slug)
                .filter(existing -> !Objects.equals(existing.id(), excludeId))
                .ifPresent(existing -> {
                    throw new BusinessException(409, "commerce.category.slug_taken", "分类标识已被使用");
                });
    }

    /**
     * 父分类必须存在、是顶层、且启用中：层级只到两级，
     * 挂到停用的分类下等于建一个店面够不着的分类。
     */
    private void requireUsableParent(Long parentId) {
        if (parentId == null) return;
        boolean usable = categories.findById(parentId)
                .map(parent -> parent.isRoot() && parent.active())
                .orElse(false);
        if (!usable) {
            throw new BusinessException(400, "commerce.category.invalid_parent",
                    "父分类不存在或不可作为父分类");
        }
    }

    private boolean hasChildren(long id, boolean onlyActive) {
        return categories.findAll().stream()
                .filter(candidate -> Objects.equals(candidate.parentId(), id))
                .anyMatch(candidate -> !onlyActive || candidate.active());
    }

    private static ProductCategoryView toView(ProductCategory category) {
        return new ProductCategoryView(category.id(), category.parentId(), category.slug(),
                category.displayName(), category.description(), category.position(), category.active());
    }
}
