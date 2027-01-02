package com.eypasoft.euframe.commerce.shared.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** 商城 JPA 存储适配器共用的分页请求与分页结果转换工具。 */
public final class JpaPages {

    private JpaPages() {
    }

    public static PageRequest request(PageWindow window) {
        Objects.requireNonNull(window, "window");
        return PageRequest.of(window.number(), window.size());
    }

    public static <T> PageResult<T> toResult(Page<T> page, PageWindow window) {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(window, "window");
        return PageResult.of(page.getContent(), window, page.getTotalElements());
    }

    public static <E, D> PageResult<D> toResult(Page<E> page, PageWindow window, Function<? super E, D> mapper) {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(mapper, "mapper");
        return PageResult.of(page.getContent().stream().map(mapper).toList(), window, page.getTotalElements());
    }

    public static <E, D> PageResult<D> toBatchResult(Page<E> page, PageWindow window,
                                                     Function<List<E>, List<D>> batchMapper) {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(batchMapper, "batchMapper");
        List<E> content = page.getContent();
        List<D> mapped = content.isEmpty() ? List.of() : batchMapper.apply(content);
        return PageResult.of(mapped, window, page.getTotalElements());
    }
}
