package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data 仓储。只被同包的适配器调用。
 *
 * <p>批量按评价 id 取图：一页十条评价逐条查图就是 N+1。</p>
 */
interface ProductEvaluationImageRepository extends JpaRepository<ProductEvaluationImageEntity, Long> {

    List<ProductEvaluationImageEntity> findByEvaluationIdInOrderByEvaluationIdAscSortOrderAsc(
            Collection<Long> evaluationIds);
}
