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
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.forum.api.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * 管理端仪表盘统计与跨模块待办角标聚合编排服务。
 *
 * <p>严格遵循六边形模块边界：不在跨模块编排层开启大事务，由各领域入站契约各自维护只读事务隔离；
 * 待办角标按当前会话是否为超级管理员（{@code ADMIN}）裁剪商城结算与版主审批计数。</p>
 */
@Service
public class AdminDashboardService {
    private static final PageWindow COUNT_PROBE = new PageWindow(0, 1);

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

    public AdminDashboardService(IdentityAccountDirectory accounts, ManageContentUseCase content) {
        this(accounts, content, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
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
            Optional<ManageMerchantPayoutsUseCase> payouts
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
        long pendingContent = safeCount(() -> content.dashboardCounts().pendingReviews());
        long pendingTopics = forum == null ? 0L
                : safeCount(() -> forum.listTopics("PENDING", null, null, 1, 1).totalElements());
        long pendingComments = comments == null ? 0L
                : safeCount(() -> comments.list(
                        new ModerateCommentsUseCase.Query(null, null, null, ModerateCommentsUseCase.Status.PENDING),
                        COUNT_PROBE).totalElements());
        long openReports = reports == null ? 0L
                : safeCount(() -> reports.summary().openTotal());

        if (!administrator) {
            return new AdminDTO.DashboardBadges(
                    pendingContent, pendingTopics, pendingComments, openReports,
                    0L, 0L, 0L, 0L, 0L, 0L
            );
        }

        long pendingModerators = moderators == null ? 0L
                : safeCount(() -> moderators.listApplications("PENDING").size());
        long pendingMerchants = merchantApplications == null ? 0L
                : safeCount(() -> merchantApplications.list(MerchantApplicationStatus.PENDING, COUNT_PROBE).totalElements());
        long pendingProducts = products == null ? 0L
                : safeCount(() -> products.list(ProductStatus.IN_REVIEW, COUNT_PROBE).totalElements());
        long escalatedAfterSales = afterSales == null ? 0L
                : safeCount(() -> afterSales.list(AfterSaleStatus.ESCALATED, COUNT_PROBE).totalElements());
        long unknownRefunds = afterSales == null ? 0L
                : safeCount(() -> afterSales.refunds(RefundStatus.UNKNOWN, COUNT_PROBE).totalElements());
        long requestedWithdrawals = payouts == null ? 0L
                : safeCount(() -> payouts.withdrawals(WithdrawalStatus.REQUESTED, COUNT_PROBE).totalElements());

        return new AdminDTO.DashboardBadges(
                pendingContent,
                pendingTopics,
                pendingComments,
                openReports,
                pendingModerators,
                pendingMerchants,
                pendingProducts,
                escalatedAfterSales,
                unknownRefunds,
                requestedWithdrawals
        );
    }

    private static long safeCount(LongSupplier supplier) {
        try {
            return Math.max(0L, supplier.getAsLong());
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }
}
