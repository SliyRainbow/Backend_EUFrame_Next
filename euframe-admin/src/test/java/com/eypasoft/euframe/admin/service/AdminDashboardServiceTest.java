package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.commerce.application.port.in.AdministerProductUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ReviewMerchantApplicationUseCase;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.forum.api.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.moderation.application.query.ReportView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminDashboardServiceTest {

    @Test
    void combinesIdentityAndAllContentStateCountsWithoutInventingTrends() {
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        when(accounts.count()).thenReturn(3_424L);
        when(content.dashboardCounts()).thenReturn(new ContentAdministrationView.DashboardCounts(
                1_001L, 12L, 800L, 64L, 100L, 25L));

        var stats = new AdminDashboardService(accounts, content).getStats();

        assertThat(stats.getTotalUsers()).isEqualTo(3_424L);
        assertThat(stats.getTotalContents()).isEqualTo(1_001L);
        assertThat(stats.getPendingReviews()).isEqualTo(12L);
        assertThat(stats.getPublishedContents()).isEqualTo(800L);
        assertThat(stats.getRejectedContents()).isEqualTo(64L);
        assertThat(stats.getDraftContents()).isEqualTo(100L);
        assertThat(stats.getArchivedContents()).isEqualTo(25L);
    }

    @Test
    void aggregatesAllBadgesForAdministratorAndZeroesAdminOnlyQueuesForEditor() {
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        ManageForumUseCase forum = mock(ManageForumUseCase.class);
        ModerateCommentsUseCase comments = mock(ModerateCommentsUseCase.class);
        ManageReportsUseCase reports = mock(ManageReportsUseCase.class);
        ManageForumModeratorsUseCase moderators = mock(ManageForumModeratorsUseCase.class);
        ReviewMerchantApplicationUseCase merchantApps = mock(ReviewMerchantApplicationUseCase.class);
        AdministerProductUseCase products = mock(AdministerProductUseCase.class);
        ArbitrateAfterSaleUseCase afterSales = mock(ArbitrateAfterSaleUseCase.class);
        ManageMerchantPayoutsUseCase payouts = mock(ManageMerchantPayoutsUseCase.class);

        PageWindow probe = new PageWindow(0, 1);
        when(content.dashboardCounts()).thenReturn(new ContentAdministrationView.DashboardCounts(
                100L, 4L, 80L, 6L, 5L, 5L));
        when(forum.listTopics("PENDING", null, null, 1, 1)).thenReturn(PageResult.of(List.of(), probe, 7L));
        when(comments.list(any(), any())).thenReturn(PageResult.of(List.of(), probe, 9L));
        ReportView.Summary reportSummary = mock(ReportView.Summary.class);
        when(reportSummary.openTotal()).thenReturn(3L);
        when(reports.summary()).thenReturn(reportSummary);
        when(moderators.listApplications("PENDING")).thenReturn(
                List.of(mock(ManageForumModeratorsUseCase.ApplicationEntry.class),
                        mock(ManageForumModeratorsUseCase.ApplicationEntry.class)));
        when(merchantApps.list(eq(MerchantApplicationStatus.PENDING), any()))
                .thenReturn(PageResult.of(List.of(), probe, 5L));
        when(products.list(eq(ProductStatus.IN_REVIEW), any()))
                .thenReturn(PageResult.of(List.of(), probe, 8L));
        when(afterSales.list(eq(AfterSaleStatus.ESCALATED), any()))
                .thenReturn(PageResult.of(List.of(), probe, 2L));
        when(afterSales.refunds(eq(RefundStatus.UNKNOWN), any()))
                .thenReturn(PageResult.of(List.of(), probe, 1L));
        when(payouts.withdrawals(eq(WithdrawalStatus.REQUESTED), any()))
                .thenReturn(PageResult.of(List.of(), probe, 6L));

        AdminDashboardService service = new AdminDashboardService(
                accounts,
                content,
                Optional.of(forum),
                Optional.of(comments),
                Optional.of(reports),
                Optional.of(moderators),
                Optional.of(merchantApps),
                Optional.of(products),
                Optional.of(afterSales),
                Optional.of(payouts)
        );

        var editorBadges = service.getBadges(false);
        assertThat(editorBadges.getContent()).isEqualTo(4L);
        assertThat(editorBadges.getForumTopics()).isEqualTo(7L);
        assertThat(editorBadges.getComments()).isEqualTo(9L);
        assertThat(editorBadges.getOpenReports()).isEqualTo(3L);
        assertThat(editorBadges.getModeratorApplications()).isZero();
        assertThat(editorBadges.getMerchantApplications()).isZero();
        assertThat(editorBadges.getProducts()).isZero();
        assertThat(editorBadges.getAfterSales()).isZero();
        assertThat(editorBadges.getRefunds()).isZero();
        assertThat(editorBadges.getWithdrawals()).isZero();
        verify(moderators, never()).listApplications(any());
        verify(merchantApps, never()).list(any(), any());

        var adminBadges = service.getBadges(true);
        assertThat(adminBadges.getModeratorApplications()).isEqualTo(2L);
        assertThat(adminBadges.getMerchantApplications()).isEqualTo(5L);
        assertThat(adminBadges.getProducts()).isEqualTo(8L);
        assertThat(adminBadges.getAfterSales()).isEqualTo(2L);
        assertThat(adminBadges.getRefunds()).isEqualTo(1L);
        assertThat(adminBadges.getWithdrawals()).isEqualTo(6L);
    }
}
