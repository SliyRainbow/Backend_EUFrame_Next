package com.eypasoft.euframe.commerce.shared.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JpaPagesTest {

    @Test
    void requestCreatesZeroBasedUnsortedPageRequest() {
        PageWindow window = new PageWindow(2, 15);

        PageRequest request = JpaPages.request(window);

        assertThat(request.getPageNumber()).isEqualTo(2);
        assertThat(request.getPageSize()).isEqualTo(15);
        assertThat(request.getSort()).isEqualTo(Sort.unsorted());
    }

    @Test
    void toResultPreservesIdentityContentAndMetadata() {
        PageWindow window = new PageWindow(1, 2);
        Page<Long> page = new PageImpl<>(List.of(101L, 102L), JpaPages.request(window), 5L);

        PageResult<Long> result = JpaPages.toResult(page, window);

        assertThat(result.content()).containsExactly(101L, 102L);
        assertThat(result.totalElements()).isEqualTo(5L);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.number()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.first()).isFalse();
        assertThat(result.last()).isFalse();
        assertThat(result.empty()).isFalse();
        assertThat(result.numberOfElements()).isEqualTo(2);
    }

    @Test
    void toResultMapsItemsAndPreservesMetadata() {
        PageWindow window = new PageWindow(0, 3);
        Page<Integer> page = new PageImpl<>(List.of(1, 2, 3), JpaPages.request(window), 3L);

        PageResult<String> result = JpaPages.toResult(page, window, n -> "item-" + n);

        assertThat(result.content()).containsExactly("item-1", "item-2", "item-3");
        assertThat(result.totalElements()).isEqualTo(3L);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.number()).isEqualTo(0);
        assertThat(result.size()).isEqualTo(3);
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isTrue();
        assertThat(result.empty()).isFalse();
        assertThat(result.numberOfElements()).isEqualTo(3);
    }

    @Test
    void toResultHandlesEmptyPage() {
        PageWindow window = new PageWindow(0, 10);
        Page<Integer> page = new PageImpl<>(List.of(), JpaPages.request(window), 0L);

        PageResult<String> result = JpaPages.toResult(page, window, Object::toString);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();
        assertThat(result.totalPages()).isZero();
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isTrue();
        assertThat(result.empty()).isTrue();
        assertThat(result.numberOfElements()).isZero();
    }

    @Test
    void toBatchResultInvokesBatchMapperOnceWithPageContent() {
        PageWindow window = new PageWindow(0, 2);
        Page<Integer> page = new PageImpl<>(List.of(10, 20), JpaPages.request(window), 5L);
        AtomicInteger calls = new AtomicInteger();

        PageResult<String> result = JpaPages.toBatchResult(page, window, items -> {
            calls.incrementAndGet();
            return items.stream().map(v -> "batch-" + v).toList();
        });

        assertThat(calls.get()).isEqualTo(1);
        assertThat(result.content()).containsExactly("batch-10", "batch-20");
        assertThat(result.totalElements()).isEqualTo(5L);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isFalse();
        assertThat(result.empty()).isFalse();
        assertThat(result.numberOfElements()).isEqualTo(2);
    }

    @Test
    void toBatchResultSkipsBatchMapperOnEmptyPageWhilePreservingTotals() {
        PageWindow window = new PageWindow(2, 5);
        Page<Integer> page = new PageImpl<>(List.of(), JpaPages.request(window), 7L);
        AtomicInteger calls = new AtomicInteger();

        PageResult<String> result = JpaPages.toBatchResult(page, window, items -> {
            calls.incrementAndGet();
            return List.of("unexpected");
        });

        assertThat(calls.get()).isZero();
        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isEqualTo(7L);
        assertThat(result.totalPages()).isEqualTo(2);
        assertThat(result.number()).isEqualTo(2);
        assertThat(result.size()).isEqualTo(5);
        assertThat(result.first()).isFalse();
        assertThat(result.last()).isTrue();
        assertThat(result.empty()).isTrue();
        assertThat(result.numberOfElements()).isZero();
    }

    @Test
    void rejectsNullArguments() {
        PageWindow window = new PageWindow(0, 10);
        Page<Integer> emptyPage = Page.empty();

        assertThatThrownBy(() -> JpaPages.request(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> JpaPages.toResult(null, window)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> JpaPages.toResult(emptyPage, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> JpaPages.toResult(emptyPage, window, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> JpaPages.toBatchResult(emptyPage, window, null)).isInstanceOf(NullPointerException.class);
    }
}
