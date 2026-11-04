package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.AdministerProductCategoryUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ProductCategoryView;
import com.eypasoft.euframe.common.response.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商品分类的后台管理：增删改、启停。
 *
 * <p>只依赖 commerce 的入站端口，不碰它的实现——admin 是 BFF。</p>
 *
 * <p>分类管理不记操作人：表上没有这类列，类级 {@code @PreAuthorize} 已保证只有管理员能进来。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/admin/commerce/categories")
@Validated
public class AdminProductCategoryController {

    private final AdministerProductCategoryUseCase categories;

    public AdminProductCategoryController(AdministerProductCategoryUseCase categories) {
        this.categories = categories;
    }

    /** 全量分类（含停用），按 position、id 排序。分类是运营级小数据，不分页。 */
    @GetMapping
    public Result<List<ProductCategoryView>> list() {
        return Result.success(categories.listAll());
    }

    @PostMapping
    public Result<ProductCategoryView> create(@Valid @RequestBody CategoryRequest request) {
        return Result.success(categories.create(request.slug(), request.displayName(),
                request.description(), request.parentId(), request.position()));
    }

    @PutMapping("/{categoryId}")
    public Result<ProductCategoryView> update(@PathVariable long categoryId,
                                              @Valid @RequestBody CategoryRequest request) {
        return Result.success(categories.update(categoryId, request.slug(), request.displayName(),
                request.description(), request.parentId(), request.position()));
    }

    @PostMapping("/{categoryId}/activate")
    public Result<ProductCategoryView> activate(@PathVariable long categoryId) {
        return Result.success(categories.changeActive(categoryId, true));
    }

    /** 停用。还有启用中子分类的分类会被用例拒绝——先停用或迁移它们。 */
    @PostMapping("/{categoryId}/deactivate")
    public Result<ProductCategoryView> deactivate(@PathVariable long categoryId) {
        return Result.success(categories.changeActive(categoryId, false));
    }

    /** 删除。还有子分类（不论启停）时拒绝；其下商品落回未分类，不跟着删。 */
    @DeleteMapping("/{categoryId}")
    public Result<Void> delete(@PathVariable long categoryId) {
        categories.delete(categoryId);
        return Result.success(null);
    }

    record CategoryRequest(
            @NotBlank @Size(max = 60) @Pattern(regexp = "^[a-z0-9][a-z0-9-]*$") String slug,
            @NotBlank @Size(max = 60) String displayName,
            @Size(max = 300) String description,
            Long parentId,
            @Min(0) int position
    ) { }
}
