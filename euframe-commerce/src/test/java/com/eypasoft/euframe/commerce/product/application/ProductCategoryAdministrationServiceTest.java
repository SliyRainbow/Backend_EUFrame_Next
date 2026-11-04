package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.ProductCategoryView;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductCategoryAdministrationServiceTest {

    private InMemoryProductCategories categories;
    private ProductCategoryAdministrationService service;

    @BeforeEach
    void setUp() {
        categories = new InMemoryProductCategories();
        service = new ProductCategoryAdministrationService(categories);
    }

    /** 直接落一个已落库的顶层分类。id 显式给正数——rehydrate 只还原已落库的事实。 */
    private ProductCategory seedRoot(long id, String slug, boolean active) {
        return categories.seed(ProductCategory.rehydrate(id, null, slug, slug + "-名称", null, (int) id, active));
    }

    // ------------------------------------------------------------------
    // 新建
    // ------------------------------------------------------------------

    @Test
    void creatingAssignsAnIdAndActivatesImmediately() {
        ProductCategoryView created = service.create("physical", "实物商品", "需要物流发货", null, 0);

        assertThat(created.id()).isPositive();
        assertThat(created.active()).isTrue();
        assertThat(created.parentId()).isNull();
    }

    @Test
    void aSlugCanOnlyBeTakenOnce() {
        seedRoot(1L, "physical", true);

        assertThatThrownBy(() -> service.create("physical", "另一个实物分类", null, null, 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被使用");
    }

    @Test
    void theParentMustExistBeTopLevelAndActive() {
        ProductCategory root = seedRoot(1L, "physical", true);
        // 非顶层：两级层级下子分类不能再当爹
        categories.seed(ProductCategory.rehydrate(2L, root.id(), "acrylic", "亚克力", null, 0, true));
        // 停用的分类：挂上去店面就够不着了
        seedRoot(3L, "retired", false);

        assertThatThrownBy(() -> service.create("x", "孤儿", null, 999L, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可作为父分类");
        assertThatThrownBy(() -> service.create("y", "三代同堂", null, 2L, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可作为父分类");
        assertThatThrownBy(() -> service.create("z", "挂到停用分类下", null, 3L, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可作为父分类");

        assertThatCode(() -> service.create("ok", "正常的子分类", null, root.id(), 0))
                .doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------
    // 修改
    // ------------------------------------------------------------------

    @Test
    void updatingChangesFieldsAndCanReparent() {
        ProductCategory root = seedRoot(1L, "physical", true);
        ProductCategory child = categories.seed(
                ProductCategory.rehydrate(2L, null, "acrylic", "亚克力", null, 0, true));

        ProductCategoryView updated = service.update(child.id(), "acrylic-stand", "亚克力立牌", "12cm", root.id(), 5);

        assertThat(updated.slug()).isEqualTo("acrylic-stand");
        assertThat(updated.displayName()).isEqualTo("亚克力立牌");
        assertThat(updated.parentId()).isEqualTo(root.id());
        assertThat(updated.position()).isEqualTo(5);
    }

    @Test
    void updatingAMissingCategoryIsA404() {
        assertThatThrownBy(() -> service.update(999L, "ghost", "不存在", null, null, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分类不存在");
    }

    @Test
    void renamingToATakenSlugFailsButKeepingYourOwnIsFine() {
        seedRoot(1L, "physical", true);
        ProductCategory other = seedRoot(2L, "decoration", true);

        assertThatThrownBy(() -> service.update(other.id(), "physical", "装饰", null, null, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被使用");

        // slug 原样提交不该被视为撞车——否则「只改个名称」永远保存不了
        assertThatCode(() -> service.update(other.id(), "decoration", "站点装扮", null, null, 0))
                .doesNotThrowAnyException();
    }

    @Test
    void aCategoryCannotBeMovedUnderItself() {
        ProductCategory root = seedRoot(1L, "physical", true);

        // 它此刻是顶层、启用中，应用层的父规则拦不住「自己当自己爹」，由聚合兜住
        assertThatThrownBy(() -> service.update(root.id(), "physical", "实物商品", null, root.id(), 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可作为父分类");
    }

    // ------------------------------------------------------------------
    // 启停
    // ------------------------------------------------------------------

    @Test
    void aCategoryWithActiveChildrenCannotBeDeactivated() {
        ProductCategory root = seedRoot(1L, "physical", true);
        categories.seed(ProductCategory.rehydrate(2L, root.id(), "acrylic", "亚克力", null, 0, true));

        assertThatThrownBy(() -> service.changeActive(root.id(), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先停用或迁移其子分类");
    }

    @Test
    void aCategoryWhoseChildrenAreAllInactiveCanBeDeactivated() {
        ProductCategory root = seedRoot(1L, "physical", true);
        categories.seed(ProductCategory.rehydrate(2L, root.id(), "acrylic", "亚克力", null, 0, false));

        ProductCategoryView deactivated = service.changeActive(root.id(), false);

        assertThat(deactivated.active()).isFalse();
    }

    @Test
    void reactivatingHasNoExtraRules() {
        ProductCategory root = seedRoot(1L, "physical", false);

        assertThat(service.changeActive(root.id(), true).active()).isTrue();
    }

    // ------------------------------------------------------------------
    // 删除
    // ------------------------------------------------------------------

    @Test
    void aCategoryWithAnyChildCannotBeDeleted() {
        ProductCategory root = seedRoot(1L, "physical", true);
        // 停用的子分类也算：删掉父分类不该静默带走任何东西
        categories.seed(ProductCategory.rehydrate(2L, root.id(), "acrylic", "亚克力", null, 0, false));

        assertThatThrownBy(() -> service.delete(root.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先迁移或删除其子分类");
    }

    @Test
    void aChildlessCategoryCanBeDeletedAndAMissingOneIsA404() {
        ProductCategory root = seedRoot(1L, "physical", true);

        service.delete(root.id());

        assertThat(categories.contains(root.id())).isFalse();
        assertThatThrownBy(() -> service.delete(999L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分类不存在");
    }

    // ------------------------------------------------------------------
    // 列表
    // ------------------------------------------------------------------

    @Test
    void listAllIncludesInactiveCategoriesOrderedByPositionThenId() {
        seedRoot(1L, "late", true);
        categories.seed(ProductCategory.rehydrate(2L, null, "first", "第一", null, 0, true));
        // 停用的也要在：后台管理的就是全量
        categories.seed(ProductCategory.rehydrate(3L, null, "retired", "已停用", null, 0, false));

        List<ProductCategoryView> all = service.listAll();

        assertThat(all).extracting(ProductCategoryView::slug)
                .containsExactly("first", "retired", "late");
        assertThat(all.get(1).active()).isFalse();
    }
}
