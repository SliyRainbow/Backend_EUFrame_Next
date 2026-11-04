package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductCategoryTest {

    // ------------------------------------------------------------------
    // 新建时的不变量
    // ------------------------------------------------------------------

    @Test
    void aNewCategoryIsActiveAndUnsaved() {
        ProductCategory category = ProductCategory.create("physical", "实物商品", "需要物流发货", null, 0);

        assertThat(category.id()).isEqualTo(ProductCategory.UNSAVED_ID);
        assertThat(category.active()).isTrue();
        assertThat(category.isRoot()).isTrue();
    }

    @Test
    void namesAreTrimmedAndBlankDescriptionsBecomeNull() {
        ProductCategory category = ProductCategory.create("physical", "  实物商品  ", "   ", null, 0);

        assertThat(category.displayName()).isEqualTo("实物商品");
        // 「有描述但全是空格」不该和「没有描述」分化成两种情况
        assertThat(category.description()).isNull();
    }

    @Test
    void theSlugMustMatchTheDatabaseShape() {
        // 与 ck_product_category_slug 同一个正则：在这里报可读的错误，而不是走到数据库撞 CHECK
        assertThatThrownBy(() -> ProductCategory.create("Physical", "实物商品", null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式不合法");
        assertThatThrownBy(() -> ProductCategory.create("-physical", "实物商品", null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式不合法");
        assertThatThrownBy(() -> ProductCategory.create(" ", "实物商品", null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式不合法");
        assertThatThrownBy(() -> ProductCategory.create(null, "实物商品", null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式不合法");
        assertThatThrownBy(() -> ProductCategory.create("a".repeat(61), "实物商品", null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("过长");

        assertThatCode(() -> ProductCategory.create("ac-001", "实物商品", null, null, 0))
                .doesNotThrowAnyException();
    }

    @Test
    void theDisplayNameMustBePresentAndFitTheColumn() {
        assertThatThrownBy(() -> ProductCategory.create("physical", "  ", null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能为空");
        assertThatThrownBy(() -> ProductCategory.create("physical", "名".repeat(61), null, null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("过长");
    }

    @Test
    void theDescriptionMustFitTheColumn() {
        assertThatThrownBy(() -> ProductCategory.create("physical", "实物商品", "描".repeat(301), null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("过长");
    }

    @Test
    void negativePositionsAndBogusParentIdsAreProgrammingErrors() {
        // Web 层已用 @Min(0) 挡过一轮；走到这里还违规，说明有调用方绕过了校验
        assertThatThrownBy(() -> ProductCategory.create("physical", "实物商品", null, null, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProductCategory.create("physical", "实物商品", null, 0L, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rehydrateOnlyRestoresWhatWasPersisted() {
        assertThatThrownBy(() -> ProductCategory.rehydrate(0L, null, "physical", "实物商品", null, 0, true))
                .isInstanceOf(IllegalArgumentException.class);

        ProductCategory category = ProductCategory.rehydrate(7L, 3L, "acrylic", "亚克力", "立牌挂件", 2, false);
        assertThat(category.id()).isEqualTo(7L);
        assertThat(category.parentId()).isEqualTo(3L);
        assertThat(category.active()).isFalse();
        assertThat(category.isRoot()).isFalse();
    }

    // ------------------------------------------------------------------
    // 意图方法
    // ------------------------------------------------------------------

    @Test
    void updateRevalidatesEverythingItTouches() {
        ProductCategory category = ProductCategory.rehydrate(7L, null, "physical", "实物商品", null, 0, true);

        category.update("goods", "  百货  ", "新描述", 3);

        assertThat(category.slug()).isEqualTo("goods");
        assertThat(category.displayName()).isEqualTo("百货");
        assertThat(category.description()).isEqualTo("新描述");
        assertThat(category.position()).isEqualTo(3);

        assertThatThrownBy(() -> category.update("BAD SLUG", "百货", null, 0))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式不合法");
    }

    @Test
    void aCategoryCannotBecomeItsOwnParent() {
        ProductCategory category = ProductCategory.rehydrate(7L, null, "physical", "实物商品", null, 0, true);

        // 单行 CHECK 兜底的同一条规则，领域层先给出可读的错误
        assertThatThrownBy(() -> category.moveTo(7L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可作为父分类");

        category.moveTo(3L);
        assertThat(category.parentId()).isEqualTo(3L);
        assertThat(category.isRoot()).isFalse();

        category.moveTo(null);
        assertThat(category.isRoot()).isTrue();
    }

    @Test
    void activationIsAPlainToggleWithNoSingleRowRules() {
        // 「还有启用中子分类时不许停用」是跨行规则，在应用层；聚合本身只做翻转
        ProductCategory category = ProductCategory.rehydrate(7L, null, "physical", "实物商品", null, 0, true);

        category.deactivate();
        assertThat(category.active()).isFalse();

        category.activate();
        assertThat(category.active()).isTrue();
    }
}
