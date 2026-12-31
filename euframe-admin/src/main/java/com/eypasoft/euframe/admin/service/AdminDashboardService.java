package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.commerce.application.port.in.AdministerProductUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ReviewMerchantApplicationUseCase;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.forum.api.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * 管理端仪表盘统计与跨模块待办角标聚合编排服务。
 *
 * <p>严格遵循六边形模块边界：不在跨模块编排层开启大事务，由各领域入站契约各自维护只读事务隔离；
 * 待办角标按当前会话是否为超级管理员（{@code ADMIN}）裁剪商城结算与版主审批计数，并通过有界线程池并行扇出。</p>
 */
@Service
public class AdminDashboardService {
    private static final ModerateCommentsUseCase.Query PENDING_COMMENTS_QUERY =
            new ModerateCommentsUseCase.Query(null, null, null, ModerateCommentsUseCase.Status.PENDING);

    private final IdentityAccountDirectory accounts;
    private final ManageContentUseCase content;
    private final ManageForumUseCase forum;
    private final ModerateCommentsUseCase comments;
    private final ManageReportsUseCase reports;
    private final ManageForumModeratorsUseCase moderators;
    private final ReviewMerchantApplicationUseCase merchantApplications;
    private final AdministerProductUseCase products;
    private final ArbitrateAfterSaleUseCase afterSales;
    private final ManageMerchantPayoutsUseCase payouts;
    private final Executor badgeExecutor;

    public AdminDashboardService(IdentityAccountDirectory accounts, ManageContentUseCase content) {
        this(accounts, content, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public AdminDashboardService(
            IdentityAccountDirectory accounts,
            ManageContentUseCase content,
            Optional<ManageForumUseCase> forum,
            Optional<ModerateCommentsUseCase> comments,
            Optional<ManageReportsUseCase> reports,
            Optional<ManageForumModeratorsUseCase> moderators,
            Optional<ReviewMerchantApplicationUseCase> merchantApplications,
            Optional<AdministerProductUseCase> products,
            Optional<ArbitrateAfterSaleUseCase> afterSales,
            Optional<ManageMerchantPayoutsUseCase> payouts
    ) {
        this(accounts, content, forum, comments, reports, moderators, merchantApplications, products,
                afterSales, payouts, Runnable::run);
    }

    @Autowired
    public AdminDashboardService(
            IdentityAccountDirectory accounts,
            ManageContentUseCase content,
            Optional<ManageForumUseCase> forum,
            Optional<ModerateCommentsUseCase> comments,
            Optional<ManageReportsUseCase> reports,
            Optional<ManageForumModeratorsUseCase> moderators,
            Optional<ReviewMerchantApplicationUseCase> merchantApplications,
            Optional<AdministerProductUseCase> products,
            Optional<ArbitrateAfterSaleUseCase> afterSales,
            Optional<ManageMerchantPayoutsUseCase> payouts,
            @Qualifier(AdminBadgeExecutorConfig.BEAN_NAME) Executor badgeExecutor
    ) {
        this.accounts = accounts;
        this.content = content;
        this.forum = forum.orElse(null);
        this.comments = comments.orElse(null);
        this.reports = reports.orElse(null);
        this.moderators = moderators.orElse(null);
        this.merchantApplications = merchantApplications.orElse(null);
        this.products = products.orElse(null);
        this.afterSales = afterSales.orElse(null);
        this.payouts = payouts.orElse(null);
        this.badgeExecutor = Objects.requireNonNull(badgeExecutor, "badgeExecutor");
    }

    public AdminDTO.DashboardStats getStats() {
        var counts = content.dashboardCounts();
        return new AdminDTO.DashboardStats(
                accounts.count(),
                counts.totalContents(),
                counts.pendingReviews(),
                counts.publishedContents(),
                counts.rejectedContents(),
                counts.draftContents(),
                counts.archivedContents()
        );
    }

    public AdminDTO.DashboardBadges getBadges(boolean administrator) {
        List<CompletableFuture<?>> submitted = new ArrayList<>(administrator ? 10 : 4);
        CompletableFuture<Long> pendingContent;
        CompletableFuture<Long> pendingTopics;
        CompletableFuture<Long> pendingComments;
        CompletableFuture<Long> openReports;
        CompletableFuture<Long> pendingModerators = CompletableFuture.completedFuture(0L);
        CompletableFuture<Long> pendingMerchants = CompletableFuture.completedFuture(0L);
        CompletableFuture<Long> pendingProducts = CompletableFuture.completedFuture(0L);
        CompletableFuture<Long> escalatedAfterSales = CompletableFuture.completedFuture(0L);
        CompletableFuture<Long> unknownRefunds = CompletableFuture.completedFuture(0L);
        CompletableFuture<Long> requestedWithdrawals = CompletableFuture.completedFuture(0L);

        try {
            pendingContent = submitCount(submitted, content::countPendingReviews);
            pendingTopics = forum == null
                    ? CompletableFuture.completedFuture(0L)
                    : submitCount(submitted, () -> forum.countTopics("PENDING"));
            pendingComments = comments == null
                    ? CompletableFuture.completedFuture(0L)
                    : submitCount(submitted, () -> comments.count(PENDING_COMMENTS_QUERY));
            openReports = reports == null
                    ? CompletableFuture.completedFuture(0L)
                    : submitCount(submitted, reports::countOpen);

            if (administrator) {
                pendingModerators = moderators == null
                        ? CompletableFuture.completedFuture(0L)
                        : submitCount(submitted, () -> moderators.countApplications("PENDING"));
                pendingMerchants = merchantApplications == null
                        ? CompletableFuture.completedFuture(0L)
                        : submitCount(submitted, () -> merchantApplications.count(MerchantApplicationStatus.PENDING));
                pendingProducts = products == null
                        ? CompletableFuture.completedFuture(0L)
                        : submitCount(submitted, () -> products.count(ProductStatus.IN_REVIEW));
                escalatedAfterSales = afterSales == null
                        ? CompletableFuture.completedFuture(0L)
                        : submitCount(submitted, () -> afterSales.count(AfterSaleStatus.ESCALATED));
                unknownRefunds = afterSales == null
                        ? CompletableFuture.completedFuture(0L)
                        : submitCount(submitted, () -> afterSales.countRefunds(RefundStatus.UNKNOWN));
                requestedWithdrawals = payouts == null
                        ? CompletableFuture.completedFuture(0L)
                        : submitCount(submitted, () -> payouts.countWithdrawals(WithdrawalStatus.REQUESTED));
            }
        } catch (RuntimeException | Error ex) {
            cancelAll(submitted);
            throw ex;
        }

        try {
            CompletableFuture.allOf(submitted.toArray(CompletableFuture[]::new)).join();
        } catch (RuntimeException | Error ex) {
            cancelAll(submitted);
            throw ex;
        }

        return new AdminDTO.DashboardBadges(
                pendingContent.join(),
                pendingTopics.join(),
                pendingComments.join(),
                openReports.join(),
                pendingModerators.join(),
                pendingMerchants.join(),
                pendingProducts.join(),
                escalatedAfterSales.join(),
                unknownRefunds.join(),
                requestedWithdrawals.join()
        );
    }

    private CompletableFuture<Long> submitCount(List<CompletableFuture<?>> submitted, LongSupplier supplier) {
        CompletableFuture<Long> future = CompletableFuture.supplyAsync(() -> safeCount(supplier), badgeExecutor);
        submitted.add(future);
        return future;
    }

    private static void cancelAll(List<CompletableFuture<?>> futures) {
        for (CompletableFuture<?> future : futures) {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static long safeCount(LongSupplier supplier) {
        try {
            return Math.max(0L, supplier.getAsLong());
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }
}
