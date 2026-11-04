package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductStoragePort;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 把一页评价装配成展示视图：作者、所购规格、商品标题各批量取一次。
 *
 * <p>四个服务（店面、买家、商户、平台）都要做这件事，差别只在两处——
 * 要不要露出作者、要不要带商品标题。收在这里，「匿名评价与系统默认好评不下发作者」
 * 这条隐私规则就只有一处实现，不会有哪个入口漏掉。默认好评不露作者的理由：
 * 买家本人从没选择发布任何东西，露出名字等于替他公开"买过这件商品"。</p>
 *
 * <p>每种关联数据一页只查一次（三次 IN 查询），不随评价条数增长。</p>
 */
@Component
class EvaluationViewAssembler {

    private final OrderStoragePort orders;
    private final ProductStoragePort products;
    private final IdentityAccountDirectory accounts;

    EvaluationViewAssembler(OrderStoragePort orders, ProductStoragePort products,
                            IdentityAccountDirectory accounts) {
        this.orders = orders;
        this.products = products;
        this.accounts = accounts;
    }

    /** 店面：不带商品标题（本来就在那件商品的页面上），匿名与默认好评不露作者。 */
    List<EvaluationView> forStorefront(List<ProductEvaluation> evaluations) {
        return assemble(evaluations, false, false);
    }

    /** 商户后台：带商品标题，作者的露出规则与店面相同——商户与公众看到的是同一份评价。 */
    List<EvaluationView> forMerchant(List<ProductEvaluation> evaluations) {
        return assemble(evaluations, true, false);
    }

    /** 平台处置：带商品标题，一律露出作者——违规内容要追得到人。 */
    List<EvaluationView> forModeration(List<ProductEvaluation> evaluations) {
        return assemble(evaluations, true, true);
    }

    private List<EvaluationView> assemble(List<ProductEvaluation> evaluations, boolean withTitles,
                                          boolean revealAuthors) {
        if (evaluations.isEmpty()) return List.of();

        Set<Long> lineIds = evaluations.stream()
                .map(ProductEvaluation::orderLineId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        // 不需要露出的作者干脆不去查：连查都不查，就不会有哪段代码"顺手"把名字带出去
        Set<Long> authorIds = evaluations.stream()
                .filter(evaluation -> !authorWithheld(evaluation, revealAuthors))
                .map(ProductEvaluation::authorUserId)
                .collect(Collectors.toSet());
        Set<Long> productIds = withTitles
                ? evaluations.stream().map(ProductEvaluation::productId).collect(Collectors.toSet())
                : Set.of();

        Map<Long, String> skuNames = orders.findSkuNamesByLineIds(lineIds);
        Map<Long, IdentityAccountView> authors = lookupAuthors(authorIds);
        Map<Long, String> titles = productIds.isEmpty() ? Map.of() : products.findTitles(productIds);

        return evaluations.stream().map(evaluation -> new EvaluationView(
                evaluation,
                authorOf(evaluation, authors, revealAuthors),
                evaluation.orderLineId() == null ? null : skuNames.get(evaluation.orderLineId()),
                withTitles ? titles.get(evaluation.productId()) : null
        )).toList();
    }

    private Map<Long, IdentityAccountView> lookupAuthors(Collection<Long> authorIds) {
        return authorIds.isEmpty() ? Map.of() : accounts.findByIds(authorIds);
    }

    /** 这一条的作者要不要藏起来：平台视图一律露出，其余视图藏匿名评价与默认好评的作者。 */
    private static boolean authorWithheld(ProductEvaluation evaluation, boolean revealAuthors) {
        return !revealAuthors && (evaluation.anonymous() || evaluation.systemDefault());
    }

    private static EvaluationAuthor authorOf(ProductEvaluation evaluation, Map<Long, IdentityAccountView> authors,
                                             boolean revealAuthors) {
        if (authorWithheld(evaluation, revealAuthors)) return null;
        IdentityAccountView account = authors.get(evaluation.authorUserId());
        return account == null ? null
                : new EvaluationAuthor(account.id(), account.displayName(), account.avatar());
    }
}
