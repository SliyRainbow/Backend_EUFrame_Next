package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data 仓储。只被同包的适配器调用。
 *
 * <p>每种筛选各一个查询方法，而不是一个方法里拼 {@code (:param IS NULL OR ...)}：
 * 可空参数在 PostgreSQL 上要靠类型推断，出错时只在运行期报；分开写，每条查询的
 * 执行计划也各自稳定。店面与商户的排序键是 {@code (is_system_default, created_at DESC, id DESC)}——
 * 买家亲手写的评价排在系统默认好评前面，与 {@code idx_product_evaluation_product} 对齐。</p>
 */
interface ProductEvaluationRepository
        extends JpaRepository<ProductEvaluationEntity, Long>, JpaSpecificationExecutor<ProductEvaluationEntity> {

    /** 公开展示 = 未被屏蔽。店面三个查询共用，避免哪一条忘了滤屏蔽。 */
    String VISIBLE_OF_PRODUCT = " WHERE e.productId = :productId AND e.hiddenAt IS NULL";

    /** 买家写的在前、默认好评在后，各自新的在前。false 排在 true 前面。 */
    String BUYER_WRITTEN_FIRST = " ORDER BY e.systemDefault ASC, e.createdAt DESC, e.id DESC";

    /** 带晒图判定：同包的图片实体做 EXISTS，不把图片行 JOIN 进来（一条评价多张图会把它重复成多行）。 */
    String HAS_IMAGES_CONDITION = "EXISTS (SELECT 1 FROM ProductEvaluationImageEntity i WHERE i.evaluationId = e.id)";

    /** 带晒图过滤条件。 */
    String HAS_IMAGES = " AND " + HAS_IMAGES_CONDITION;

    /**
     * 查询本店商品的公开评价。
     *
     * <p>按商品当前的 merchant_id 限定店铺，避免在评价中维护重复的商户归属。</p>
     */
    String VISIBLE_OF_MERCHANT = " WHERE e.hiddenAt IS NULL AND e.productId IN"
            + " (SELECT p.id FROM ProductEntity p WHERE p.merchantId = :merchantId)";

    boolean existsByOrderLineId(Long orderLineId);

    List<ProductEvaluationEntity> findByOrderLineIdIn(Collection<Long> orderLineIds);

    @Query("SELECT e FROM ProductEvaluationEntity e" + VISIBLE_OF_PRODUCT
            + " AND e.score BETWEEN :minScore AND :maxScore" + BUYER_WRITTEN_FIRST)
    Page<ProductEvaluationEntity> findVisibleByProductAndScore(@Param("productId") Long productId,
                                                              @Param("minScore") short minScore,
                                                              @Param("maxScore") short maxScore,
                                                              Pageable pageable);

    @Query("SELECT e FROM ProductEvaluationEntity e" + VISIBLE_OF_PRODUCT + HAS_IMAGES + BUYER_WRITTEN_FIRST)
    Page<ProductEvaluationEntity> findVisibleWithImagesByProduct(@Param("productId") Long productId,
                                                                Pageable pageable);

    /**
     * 汇总：各星级各几条，顺带数出其中的默认好评与带晒图条数——同一次分组扫描里算完，不为它们多跑查询。
     * 平均分与好中差计数由领域的 EvaluationSummary 从它推出。
     */
    @Query("SELECT e.score AS score, COUNT(e) AS total,"
            + " SUM(CASE WHEN e.systemDefault = true THEN 1 ELSE 0 END) AS systemDefaults,"
            + " SUM(CASE WHEN " + HAS_IMAGES_CONDITION + " THEN 1 ELSE 0 END) AS withImages"
            + " FROM ProductEvaluationEntity e" + VISIBLE_OF_PRODUCT + " GROUP BY e.score")
    List<ScoreCount> countVisibleByScore(@Param("productId") Long productId);


    @Query("SELECT e FROM ProductEvaluationEntity e" + VISIBLE_OF_MERCHANT + BUYER_WRITTEN_FIRST)
    Page<ProductEvaluationEntity> findVisibleByMerchant(@Param("merchantId") Long merchantId, Pageable pageable);

    @Query("SELECT e FROM ProductEvaluationEntity e" + VISIBLE_OF_MERCHANT
            + " AND e.repliedAt IS NOT NULL" + BUYER_WRITTEN_FIRST)
    Page<ProductEvaluationEntity> findVisibleRepliedByMerchant(@Param("merchantId") Long merchantId,
                                                              Pageable pageable);

    /** 待回复：默认好评不算——买家什么也没说，商户无从回复，放进来就会永远挂着。 */
    @Query("SELECT e FROM ProductEvaluationEntity e" + VISIBLE_OF_MERCHANT
            + " AND e.repliedAt IS NULL AND e.systemDefault = false" + BUYER_WRITTEN_FIRST)
    Page<ProductEvaluationEntity> findVisibleUnrepliedByMerchant(@Param("merchantId") Long merchantId,
                                                                Pageable pageable);

    Page<ProductEvaluationEntity> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    Page<ProductEvaluationEntity> findByHiddenAtIsNullOrderByCreatedAtDescIdDesc(Pageable pageable);

    Page<ProductEvaluationEntity> findByHiddenAtIsNotNullOrderByCreatedAtDescIdDesc(Pageable pageable);

    /** {@link #countVisibleByScore} 的投影。 */
    interface ScoreCount {
        Short getScore();

        Long getTotal();

        Long getSystemDefaults();

        Long getWithImages();
    }
}
