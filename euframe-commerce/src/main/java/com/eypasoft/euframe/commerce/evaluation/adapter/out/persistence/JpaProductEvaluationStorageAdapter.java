package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.evaluation.application.EvaluationFilter;
import com.eypasoft.euframe.commerce.evaluation.application.ReplyFilter;
import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationImages;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSentiment;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.shared.adapter.out.persistence.JpaPages;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 商品评价存储端口的 JPA 实现。
 *
 * <p>职责只有实体与聚合互转、分页翻译、以及「新建时连同晒图一起写」。
 * 业务判断（谁能评、能不能回复、能不能屏蔽）都在聚合与应用层。
 * 列表一律批量装配晒图（一次 IN 查询），不随评价条数增长。</p>
 */
@Component
class JpaProductEvaluationStorageAdapter implements ProductEvaluationPersistencePort {

    private final ProductEvaluationRepository evaluations;
    private final ProductEvaluationImageRepository images;
    private final Clock clock;

    @Autowired
    JpaProductEvaluationStorageAdapter(ProductEvaluationRepository evaluations,
                                       ProductEvaluationImageRepository images) {
        this(evaluations, images, Clock.systemUTC());
    }

    JpaProductEvaluationStorageAdapter(ProductEvaluationRepository evaluations,
                                       ProductEvaluationImageRepository images, Clock clock) {
        this.evaluations = evaluations;
        this.images = images;
        this.clock = clock;
    }

    @Override
    public ProductEvaluation save(ProductEvaluation evaluation) {
        if (evaluation.id() == ProductEvaluation.UNSAVED_ID) {
            return insert(evaluation);
        }
        // 已有评价只会改回复与屏蔽：提交时定下的列在映射上就是 updatable=false
        ProductEvaluationEntity entity = evaluations.findById(evaluation.id())
                .orElseThrow(() -> new IllegalStateException("evaluation vanished: " + evaluation.id()));
        applyMutableState(entity, evaluation);
        entity.setUpdatedAt(clock.instant());
        ProductEvaluationEntity saved = evaluations.save(entity);
        return toDomain(saved, evaluation.images());
    }

    private ProductEvaluation insert(ProductEvaluation evaluation) {
        ProductEvaluationEntity entity = new ProductEvaluationEntity(
                evaluation.productId(), evaluation.orderLineId(), evaluation.authorUserId(),
                (short) evaluation.score(), evaluation.content(), evaluation.anonymous(), evaluation.createdAt());
        applyMutableState(entity, evaluation);
        ProductEvaluationEntity saved = evaluations.save(entity);
        List<String> urls = evaluation.images().urls();
        List<ProductEvaluationImageEntity> rows = new ArrayList<>(urls.size());
        for (int index = 0; index < urls.size(); index++) {
            rows.add(new ProductEvaluationImageEntity(saved.getId(), index, urls.get(index), evaluation.createdAt()));
        }
        images.saveAll(rows);
        return toDomain(saved, evaluation.images());
    }

    @Override
    public Optional<ProductEvaluation> findById(long evaluationId) {
        return evaluations.findById(evaluationId).map(entity -> toDomainBatch(List.of(entity)).getFirst());
    }

    @Override
    public boolean existsByOrderLine(long orderLineId) {
        return evaluations.existsByOrderLineId(orderLineId);
    }

    @Override
    public List<ProductEvaluation> findByOrderLineIds(Collection<Long> orderLineIds) {
        if (orderLineIds == null || orderLineIds.isEmpty()) return List.of();
        return toDomainBatch(evaluations.findByOrderLineIdIn(orderLineIds));
    }

    @Override
    public PageResult<ProductEvaluation> findVisibleByProduct(long productId, EvaluationFilter filter,
                                                              PageWindow window) {
        PageRequest request = JpaPages.request(window);
        Page<ProductEvaluationEntity> page;
        if (filter == EvaluationFilter.WITH_IMAGES) {
            page = evaluations.findVisibleWithImagesByProduct(productId, request);
        } else {
            // ALL 就是 1–5 星全区间：与好中差共用一条查询，不另写一份只差条件的 SQL
            EvaluationSentiment sentiment = filter.sentiment();
            short min = (short) (sentiment == null ? 1 : sentiment.minScore());
            short max = (short) (sentiment == null ? 5 : sentiment.maxScore());
            page = evaluations.findVisibleByProductAndScore(productId, min, max, request);
        }
        return JpaPages.toBatchResult(page, window, this::toDomainBatch);
    }

    @Override
    public EvaluationSummary summarizeVisible(long productId) {
        List<ProductEvaluationRepository.ScoreCount> rows = evaluations.countVisibleByScore(productId);
        Map<Integer, Long> countByScore = rows.stream()
                .collect(Collectors.toMap(row -> row.getScore().intValue(), ProductEvaluationRepository.ScoreCount::getTotal));
        long withImages = rows.stream().mapToLong(row -> row.getWithImages() == null ? 0 : row.getWithImages()).sum();
        long systemDefaults = rows.stream().mapToLong(row -> row.getSystemDefaults() == null ? 0 : row.getSystemDefaults()).sum();
        return new EvaluationSummary(countByScore, withImages, systemDefaults);
    }

    @Override
    public PageResult<ProductEvaluation> findVisibleByMerchant(long merchantId, ReplyFilter filter,
                                                               PageWindow window) {
        PageRequest request = JpaPages.request(window);
        Page<ProductEvaluationEntity> page = switch (filter) {
            case ALL -> evaluations.findVisibleByMerchant(merchantId, request);
            case REPLIED -> evaluations.findVisibleRepliedByMerchant(merchantId, request);
            case UNREPLIED -> evaluations.findVisibleUnrepliedByMerchant(merchantId, request);
        };
        return JpaPages.toBatchResult(page, window, this::toDomainBatch);
    }

    @Override
    public PageResult<ProductEvaluation> findForModeration(EvaluationVisibility filter, PageWindow window) {
        PageRequest request = JpaPages.request(window);
        Page<ProductEvaluationEntity> page = switch (filter) {
            case ALL -> evaluations.findAllByOrderByCreatedAtDescIdDesc(request);
            case VISIBLE -> evaluations.findByHiddenAtIsNullOrderByCreatedAtDescIdDesc(request);
            case HIDDEN -> evaluations.findByHiddenAtIsNotNullOrderByCreatedAtDescIdDesc(request);
        };
        return JpaPages.toBatchResult(page, window, this::toDomainBatch);
    }

    @Override
    public PageResult<ProductEvaluation> findForModeration(
            ModerateEvaluationUseCase.Query query, PageWindow window
    ) {
        if (query.focus() == ModerateEvaluationUseCase.ModerationFocus.ALL
                && query.keyword() == null
                && query.productId() == null
                && query.authorUserId() == null) {
            return findForModeration(query.visibility(), window);
        }
        PageRequest request = PageRequest.of(
                window.number(),
                window.size(),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );
        Specification<ProductEvaluationEntity> spec = (root, criteriaQuery, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (query.visibility() == EvaluationVisibility.VISIBLE) {
                predicates.add(cb.isNull(root.get("hiddenAt")));
            } else if (query.visibility() == EvaluationVisibility.HIDDEN) {
                predicates.add(cb.isNotNull(root.get("hiddenAt")));
            }
            if (query.focus() == ModerateEvaluationUseCase.ModerationFocus.NEGATIVE) {
                predicates.add(cb.lessThanOrEqualTo(root.get("score"), (short) 2));
            } else if (query.focus() == ModerateEvaluationUseCase.ModerationFocus.WITH_IMAGES) {
                Subquery<Integer> hasImage = criteriaQuery.subquery(Integer.class);
                Root<ProductEvaluationImageEntity> imageRoot = hasImage.from(ProductEvaluationImageEntity.class);
                hasImage.select(cb.literal(1))
                        .where(cb.equal(imageRoot.get("evaluationId"), root.get("id")));
                predicates.add(cb.exists(hasImage));
            }
            if (query.productId() != null) {
                predicates.add(cb.equal(root.get("productId"), query.productId()));
            }
            if (query.authorUserId() != null) {
                predicates.add(cb.equal(root.get("authorUserId"), query.authorUserId()));
            }
            String pattern = SqlLikePatterns.containsLower(query.keyword());
            if (pattern != null) {
                predicates.add(cb.or(
                        cb.and(
                                cb.isNotNull(root.get("content")),
                                cb.like(cb.lower(root.get("content")), pattern, '\\')
                        ),
                        cb.and(
                                cb.isNotNull(root.get("replyContent")),
                                cb.like(cb.lower(root.get("replyContent")), pattern, '\\')
                        )
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return JpaPages.toBatchResult(evaluations.findAll(spec, request), window, this::toDomainBatch);
    }

    private static void applyMutableState(ProductEvaluationEntity entity, ProductEvaluation evaluation) {
        ProductEvaluation.Reply reply = evaluation.reply();
        entity.applyReply(reply == null ? null : reply.content(), reply == null ? null : reply.repliedAt());
        ProductEvaluation.Hiding hiding = evaluation.hiding();
        entity.applyHiding(hiding == null ? null : hiding.hiddenBy(),
                hiding == null ? null : hiding.reason(),
                hiding == null ? null : hiding.hiddenAt());
    }

    /** 一次 IN 查询取齐这一批评价的晒图。 */
    private List<ProductEvaluation> toDomainBatch(List<ProductEvaluationEntity> entities) {
        if (entities.isEmpty()) return List.of();
        List<Long> ids = entities.stream().map(ProductEvaluationEntity::getId).toList();
        Map<Long, List<String>> urlsByEvaluation = images
                .findByEvaluationIdInOrderByEvaluationIdAscSortOrderAsc(ids).stream()
                .collect(Collectors.groupingBy(ProductEvaluationImageEntity::getEvaluationId,
                        Collectors.mapping(ProductEvaluationImageEntity::getImageUrl, Collectors.toUnmodifiableList())));
        return entities.stream()
                .map(entity -> toDomain(entity,
                        new EvaluationImages(urlsByEvaluation.getOrDefault(entity.getId(), List.of()))))
                .toList();
    }

    private static ProductEvaluation toDomain(ProductEvaluationEntity entity, EvaluationImages photos) {
        ProductEvaluation.Reply reply = entity.getReplyContent() == null ? null
                : new ProductEvaluation.Reply(entity.getReplyContent(), entity.getRepliedAt());
        ProductEvaluation.Hiding hiding = entity.getHiddenAt() == null ? null
                : new ProductEvaluation.Hiding(entity.getHiddenBy(), entity.getHiddenReason(), entity.getHiddenAt());
        return ProductEvaluation.rehydrate(entity.getId(), entity.getProductId(), entity.getOrderLineId(),
                entity.getAuthorUserId(), entity.getScore(), entity.getContent(), photos,
                entity.isAnonymous(), entity.isSystemDefault(), entity.getCreatedAt(), reply, hiding);
    }
}
