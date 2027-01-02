package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.product.application.StorefrontReadExecutorConfig;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

/**
 * 把一页评价装配成展示视图：作者（及处置人）、所购规格、商品标题与主图各批量取一次。
 *
 * <p>四个服务（店面、买家、商户、平台）都要做这件事，差别只在两处——
 * 要不要露出匿名作者、要不要带商品信息。收在这里，「匿名评价不下发作者」
 * 这条隐私规则就只有一处实现，不会有哪个入口漏掉。</p>
 *
 * <p>每种关联数据一页只查一次（三次 IN 查询），不随评价条数增长；
 * 非事务读路径下并行扇出，事务写路径下回退到当前线程串行查询。</p>
 */
@Component
class EvaluationViewAssembler {

    private final OrderPersistencePort orders;
    private final ProductPersistencePort products;
    private final IdentityAccountDirectory accounts;
    private final Executor readExecutor;

    EvaluationViewAssembler(OrderPersistencePort orders, ProductPersistencePort products,
                            IdentityAccountDirectory accounts) {
        this(orders, products, accounts, Runnable::run);
    }

    @Autowired
    EvaluationViewAssembler(OrderPersistencePort orders, ProductPersistencePort products,
                            IdentityAccountDirectory accounts,
                            @Qualifier(StorefrontReadExecutorConfig.BEAN_NAME) Executor readExecutor) {
        this.orders = orders;
        this.products = products;
        this.accounts = accounts;
        this.readExecutor = Objects.requireNonNull(readExecutor, "readExecutor");
    }

    /** 店面：不带商品标题（本来就在那件商品的页面上），匿名评价不露作者；非匿名的默认好评正常展示买家昵称与头像。 */
    List<EvaluationView> forStorefront(List<ProductEvaluation> evaluations) {
        return assemble(evaluations, false, false);
    }

    /** 商户后台：带商品标题，作者的露出规则与店面相同——商户与公众看到的是同一份评价。 */
    List<EvaluationView> forMerchant(List<ProductEvaluation> evaluations) {
        return assemble(evaluations, true, false);
    }

    /** 平台处置：带商品标题与封面，一律露出作者与处置人展示名——违规内容要追得到人。 */
    List<EvaluationView> forModeration(List<ProductEvaluation> evaluations) {
        return assemble(evaluations, true, true);
    }

    private List<EvaluationView> assemble(List<ProductEvaluation> evaluations, boolean withProducts,
                                          boolean moderationView) {
        if (evaluations.isEmpty()) return List.of();

        Set<Long> lineIds = evaluations.stream()
                .map(ProductEvaluation::orderLineId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        // 不需要露出的作者干脆不去查：连查都不查，就不会有哪段代码"顺手"把名字带出去
        Set<Long> accountIds = new LinkedHashSet<>();
        for (ProductEvaluation evaluation : evaluations) {
            if (!authorWithheld(evaluation, moderationView)) {
                accountIds.add(evaluation.authorUserId());
            }
            if (moderationView && evaluation.hiding() != null && evaluation.hiding().hiddenBy() != null) {
                accountIds.add(evaluation.hiding().hiddenBy());
            }
        }
        Set<Long> productIds = withProducts
                ? evaluations.stream().map(ProductEvaluation::productId).collect(Collectors.toSet())
                : Set.of();

        Map<Long, String> skuNames;
        Map<Long, IdentityAccountView> userMap;
        Map<Long, ProductPersistencePort.ProductBrief> productBriefs;
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            skuNames = lookupSkuNames(lineIds);
            userMap = lookupAccounts(accountIds);
            productBriefs = lookupProductBriefs(productIds);
        } else {
            var skuNamesFuture = lineIds.isEmpty()
                    ? CompletableFuture.<Map<Long, String>>completedFuture(Map.of())
                    : ParallelReads.supply(() -> orders.findSkuNamesByLineIds(lineIds), readExecutor);
            var userMapFuture = accountIds.isEmpty()
                    ? CompletableFuture.<Map<Long, IdentityAccountView>>completedFuture(Map.of())
                    : ParallelReads.supply(() -> accounts.findByIds(accountIds), readExecutor);
            var productBriefsFuture = productIds.isEmpty()
                    ? CompletableFuture.<Map<Long, ProductPersistencePort.ProductBrief>>completedFuture(Map.of())
                    : ParallelReads.supply(() -> products.findBriefs(productIds), readExecutor);
            ParallelReads.awaitAll(skuNamesFuture, userMapFuture, productBriefsFuture);
            skuNames = skuNamesFuture.join();
            userMap = userMapFuture.join();
            productBriefs = productBriefsFuture.join();
        }

        return evaluations.stream().map(evaluation -> {
            ProductPersistencePort.ProductBrief brief = withProducts ? productBriefs.get(evaluation.productId()) : null;
            String hiddenByName = null;
            if (moderationView && evaluation.hiding() != null && evaluation.hiding().hiddenBy() != null) {
                IdentityAccountView moderator = userMap.get(evaluation.hiding().hiddenBy());
                if (moderator != null) {
                    hiddenByName = moderator.displayName();
                }
            }
            return new EvaluationView(
                    evaluation,
                    authorOf(evaluation, userMap, moderationView),
                    evaluation.orderLineId() == null ? null : skuNames.get(evaluation.orderLineId()),
                    brief == null ? null : brief.title(),
                    moderationView && brief != null ? brief.coverUrl() : null,
                    hiddenByName
            );
        }).toList();
    }

    private Map<Long, String> lookupSkuNames(Collection<Long> lineIds) {
        return lineIds.isEmpty() ? Map.of() : orders.findSkuNamesByLineIds(lineIds);
    }

    private Map<Long, IdentityAccountView> lookupAccounts(Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Map.of() : accounts.findByIds(accountIds);
    }

    private Map<Long, ProductPersistencePort.ProductBrief> lookupProductBriefs(Collection<Long> productIds) {
        return productIds.isEmpty() ? Map.of() : products.findBriefs(productIds);
    }

    /** 这一条的作者要不要藏起来：平台视图一律露出，其余视图仅藏匿名评价的作者。 */
    private static boolean authorWithheld(ProductEvaluation evaluation, boolean revealAuthors) {
        return !revealAuthors && evaluation.anonymous();
    }

    private static EvaluationAuthor authorOf(ProductEvaluation evaluation, Map<Long, IdentityAccountView> authors,
                                             boolean revealAuthors) {
        if (authorWithheld(evaluation, revealAuthors)) return null;
        IdentityAccountView account = authors.get(evaluation.authorUserId());
        return account == null ? null
                : new EvaluationAuthor(account.id(), account.displayName(), account.avatar());
    }
}
