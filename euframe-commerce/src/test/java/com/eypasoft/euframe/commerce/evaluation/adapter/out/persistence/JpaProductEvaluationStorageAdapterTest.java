package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.common.model.PageWindow;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class JpaProductEvaluationStorageAdapterTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-09-24T08:00:00Z"), ZoneOffset.UTC);

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void guardsBothKeywordOrBranchesWithIsNotNullForPartialTrgmIndexes() {
        ProductEvaluationRepository evaluations = mock(ProductEvaluationRepository.class);
        ProductEvaluationImageRepository images = mock(ProductEvaluationImageRepository.class);
        when(evaluations.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        JpaProductEvaluationStorageAdapter adapter = new JpaProductEvaluationStorageAdapter(evaluations, images, FIXED_CLOCK);
        adapter.findForModeration(
                new ModerateEvaluationUseCase.Query(
                        EvaluationVisibility.ALL,
                        ModerateEvaluationUseCase.ModerationFocus.ALL,
                        "  100% 补发  ",
                        null,
                        null
                ),
                new PageWindow(0, 20)
        );

        ArgumentCaptor<Specification<ProductEvaluationEntity>> specCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(evaluations).findAll(specCaptor.capture(), any(Pageable.class));

        Root<ProductEvaluationEntity> root = mock(Root.class);
        CriteriaQuery<?> criteriaQuery = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);

        Path contentPath = mock(Path.class);
        Path replyContentPath = mock(Path.class);
        Expression<String> lowerContent = mock(Expression.class);
        Expression<String> lowerReplyContent = mock(Expression.class);

        Predicate contentNotNull = mock(Predicate.class);
        Predicate replyContentNotNull = mock(Predicate.class);
        Predicate contentLike = mock(Predicate.class);
        Predicate replyContentLike = mock(Predicate.class);
        Predicate contentBranch = mock(Predicate.class);
        Predicate replyContentBranch = mock(Predicate.class);
        Predicate keywordOr = mock(Predicate.class);
        Predicate combined = mock(Predicate.class);

        when(root.get("content")).thenReturn(contentPath);
        when(root.get("replyContent")).thenReturn(replyContentPath);
        when(cb.lower(contentPath)).thenReturn(lowerContent);
        when(cb.lower(replyContentPath)).thenReturn(lowerReplyContent);
        when(cb.isNotNull(contentPath)).thenReturn(contentNotNull);
        when(cb.isNotNull(replyContentPath)).thenReturn(replyContentNotNull);
        when(cb.like(lowerContent, "%100\\% 补发%", '\\')).thenReturn(contentLike);
        when(cb.like(lowerReplyContent, "%100\\% 补发%", '\\')).thenReturn(replyContentLike);
        when(cb.and(contentNotNull, contentLike)).thenReturn(contentBranch);
        when(cb.and(replyContentNotNull, replyContentLike)).thenReturn(replyContentBranch);
        when(cb.or(contentBranch, replyContentBranch)).thenReturn(keywordOr);
        when(cb.and(any(Predicate[].class))).thenReturn(combined);

        Predicate result = specCaptor.getValue().toPredicate(root, criteriaQuery, cb);

        assertThat(result).isSameAs(combined);
        verify(cb).isNotNull(contentPath);
        verify(cb).like(lowerContent, "%100\\% 补发%", '\\');
        verify(cb).and(contentNotNull, contentLike);
        verify(cb).isNotNull(replyContentPath);
        verify(cb).like(lowerReplyContent, "%100\\% 补发%", '\\');
        verify(cb).and(replyContentNotNull, replyContentLike);
        verify(cb).or(contentBranch, replyContentBranch);
        verify(cb).and(new Predicate[]{keywordOr});
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void skipsKeywordPredicateWhenKeywordIsBlank() {
        ProductEvaluationRepository evaluations = mock(ProductEvaluationRepository.class);
        ProductEvaluationImageRepository images = mock(ProductEvaluationImageRepository.class);
        when(evaluations.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        JpaProductEvaluationStorageAdapter adapter = new JpaProductEvaluationStorageAdapter(evaluations, images, FIXED_CLOCK);
        adapter.findForModeration(
                new ModerateEvaluationUseCase.Query(
                        EvaluationVisibility.ALL,
                        ModerateEvaluationUseCase.ModerationFocus.ALL,
                        "   ",
                        42L,
                        null
                ),
                new PageWindow(0, 20)
        );

        ArgumentCaptor<Specification<ProductEvaluationEntity>> specCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(evaluations).findAll(specCaptor.capture(), any(Pageable.class));

        Root<ProductEvaluationEntity> root = mock(Root.class);
        CriteriaQuery<?> criteriaQuery = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path productIdPath = mock(Path.class);
        Predicate productMatch = mock(Predicate.class);
        Predicate combined = mock(Predicate.class);
        when(root.get("productId")).thenReturn(productIdPath);
        when(cb.equal(productIdPath, 42L)).thenReturn(productMatch);
        when(cb.and(any(Predicate[].class))).thenReturn(combined);

        Predicate result = specCaptor.getValue().toPredicate(root, criteriaQuery, cb);

        assertThat(result).isSameAs(combined);
        verify(cb, never()).or(any(Predicate.class), any(Predicate.class));
        verify(cb).and(new Predicate[]{productMatch});
    }

    @Test
    void summarizesScoreCountsSystemDefaultsAndWithImagesInSingleRepositoryCall() {
        ProductEvaluationRepository evaluations = mock(ProductEvaluationRepository.class);
        ProductEvaluationImageRepository images = mock(ProductEvaluationImageRepository.class);
        when(evaluations.countVisibleByScore(99L)).thenReturn(List.of(
                scoreCount((short) 5, 4L, 2L, 1L),
                scoreCount((short) 3, 2L, 0L, 2L),
                scoreCount((short) 1, 1L, null, null)
        ));

        JpaProductEvaluationStorageAdapter adapter = new JpaProductEvaluationStorageAdapter(evaluations, images, FIXED_CLOCK);
        EvaluationSummary summary = adapter.summarizeVisible(99L);

        assertThat(summary.countByScore())
                .containsEntry(5, 4L)
                .containsEntry(4, 0L)
                .containsEntry(3, 2L)
                .containsEntry(2, 0L)
                .containsEntry(1, 1L);
        assertThat(summary.total()).isEqualTo(7L);
        assertThat(summary.systemDefaults()).isEqualTo(2L);
        assertThat(summary.withImages()).isEqualTo(3L);
        verify(evaluations).countVisibleByScore(99L);
        verifyNoMoreInteractions(evaluations);
        verifyNoInteractions(images);
    }

    @Test
    void summarizesEmptyProductInSingleRepositoryCall() {
        ProductEvaluationRepository evaluations = mock(ProductEvaluationRepository.class);
        ProductEvaluationImageRepository images = mock(ProductEvaluationImageRepository.class);
        when(evaluations.countVisibleByScore(100L)).thenReturn(List.of());

        JpaProductEvaluationStorageAdapter adapter = new JpaProductEvaluationStorageAdapter(evaluations, images, FIXED_CLOCK);
        EvaluationSummary summary = adapter.summarizeVisible(100L);

        assertThat(summary).isEqualTo(EvaluationSummary.empty());
        assertThat(summary.countByScore())
                .containsEntry(5, 0L)
                .containsEntry(4, 0L)
                .containsEntry(3, 0L)
                .containsEntry(2, 0L)
                .containsEntry(1, 0L);
        assertThat(summary.systemDefaults()).isZero();
        assertThat(summary.withImages()).isZero();
        verify(evaluations).countVisibleByScore(100L);
        verifyNoMoreInteractions(evaluations);
        verifyNoInteractions(images);
    }

    private static ProductEvaluationRepository.ScoreCount scoreCount(short score, long total,
                                                                     Long systemDefaults, Long withImages) {
        return new ProductEvaluationRepository.ScoreCount() {
            @Override
            public Short getScore() {
                return score;
            }

            @Override
            public Long getTotal() {
                return total;
            }

            @Override
            public Long getSystemDefaults() {
                return systemDefaults;
            }

            @Override
            public Long getWithImages() {
                return withImages;
            }
        };
    }
}
