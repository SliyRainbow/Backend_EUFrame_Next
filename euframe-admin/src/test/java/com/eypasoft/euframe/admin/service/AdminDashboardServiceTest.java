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
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminDashboardServiceTest {

    private static final ModerateCommentsUseCase.Query PENDING_COMMENTS_QUERY =
            new ModerateCommentsUseCase.Query(null, null, null, ModerateCommentsUseCase.Status.PENDING);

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
    void aggregatesAllBadgesViaCountOnlyMethodsAndZeroesAdminOnlyQueuesForEditor() {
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

        when(content.countPendingReviews()).thenReturn(4L);
        when(forum.countTopics("PENDING")).thenReturn(7L);
        when(comments.count(PENDING_COMMENTS_QUERY)).thenReturn(9L);
        when(reports.countOpen()).thenReturn(3L);
        when(moderators.countApplications("PENDING")).thenReturn(215L);
        when(merchantApps.count(MerchantApplicationStatus.PENDING)).thenReturn(5L);
        when(products.count(ProductStatus.IN_REVIEW)).thenReturn(8L);
        when(afterSales.count(AfterSaleStatus.ESCALATED)).thenReturn(2L);
        when(afterSales.countRefunds(RefundStatus.UNKNOWN)).thenReturn(1L);
        when(payouts.countWithdrawals(WithdrawalStatus.REQUESTED)).thenReturn(6L);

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

        verify(moderators, never()).countApplications(any());
        verify(merchantApps, never()).count(any());
        verify(products, never()).count(any());
        verify(afterSales, never()).count(any());
        verify(afterSales, never()).countRefunds(any());
        verify(payouts, never()).countWithdrawals(any());

        var adminBadges = service.getBadges(true);
        assertThat(adminBadges.getContent()).isEqualTo(4L);
        assertThat(adminBadges.getForumTopics()).isEqualTo(7L);
        assertThat(adminBadges.getComments()).isEqualTo(9L);
        assertThat(adminBadges.getOpenReports()).isEqualTo(3L);
        assertThat(adminBadges.getModeratorApplications()).isEqualTo(215L);
        assertThat(adminBadges.getMerchantApplications()).isEqualTo(5L);
        assertThat(adminBadges.getProducts()).isEqualTo(8L);
        assertThat(adminBadges.getAfterSales()).isEqualTo(2L);
        assertThat(adminBadges.getRefunds()).isEqualTo(1L);
        assertThat(adminBadges.getWithdrawals()).isEqualTo(6L);

        verify(content, never()).dashboardCounts();
        verify(forum, never()).listTopics(any(), any(), any(), anyInt(), anyInt());
        verify(comments, never()).list(any(), any());
        verify(reports, never()).summary();
        verify(moderators, never()).listApplications(any());
        verify(merchantApps, never()).list(any(), any());
        verify(products, never()).list(any(), any());
        verify(afterSales, never()).list(any(), any());
        verify(afterSales, never()).refunds(any(), any());
        verify(payouts, never()).withdrawals(any(), any());
    }

    @Test
    void isolatesRuntimeExceptionsPerQueueWithoutFailingOtherBadges() {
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

        when(content.countPendingReviews()).thenReturn(4L);
        when(forum.countTopics("PENDING")).thenThrow(new IllegalStateException("forum unavailable"));
        when(comments.count(PENDING_COMMENTS_QUERY)).thenReturn(-3L);
        when(reports.countOpen()).thenReturn(3L);
        when(moderators.countApplications("PENDING")).thenThrow(new RuntimeException("db timeout"));
        when(merchantApps.count(MerchantApplicationStatus.PENDING)).thenReturn(5L);
        when(products.count(ProductStatus.IN_REVIEW)).thenReturn(8L);
        when(afterSales.count(AfterSaleStatus.ESCALATED)).thenThrow(new RuntimeException("aftersale error"));
        when(afterSales.countRefunds(RefundStatus.UNKNOWN)).thenReturn(1L);
        when(payouts.countWithdrawals(WithdrawalStatus.REQUESTED)).thenReturn(6L);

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

        var badges = service.getBadges(true);
        assertThat(badges.getContent()).isEqualTo(4L);
        assertThat(badges.getForumTopics()).isZero();
        assertThat(badges.getComments()).isZero();
        assertThat(badges.getOpenReports()).isEqualTo(3L);
        assertThat(badges.getModeratorApplications()).isZero();
        assertThat(badges.getMerchantApplications()).isEqualTo(5L);
        assertThat(badges.getProducts()).isEqualTo(8L);
        assertThat(badges.getAfterSales()).isZero();
        assertThat(badges.getRefunds()).isEqualTo(1L);
        assertThat(badges.getWithdrawals()).isEqualTo(6L);
    }

    @Test
    void fansOutBadgeCountsConcurrentlyOnConfiguredExecutor() {
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        ManageForumUseCase forum = mock(ManageForumUseCase.class);
        ModerateCommentsUseCase comments = mock(ModerateCommentsUseCase.class);
        ManageReportsUseCase reports = mock(ManageReportsUseCase.class);

        CountDownLatch allStarted = new CountDownLatch(4);
        when(content.countPendingReviews()).thenAnswer(inv -> awaitAll(allStarted, 1L));
        when(forum.countTopics("PENDING")).thenAnswer(inv -> awaitAll(allStarted, 2L));
        when(comments.count(PENDING_COMMENTS_QUERY)).thenAnswer(inv -> awaitAll(allStarted, 3L));
        when(reports.countOpen()).thenAnswer(inv -> awaitAll(allStarted, 4L));

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            AdminDashboardService service = new AdminDashboardService(
                    accounts,
                    content,
                    Optional.of(forum),
                    Optional.of(comments),
                    Optional.of(reports),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    pool
            );

            var badges = service.getBadges(false);
            assertThat(badges.getContent()).isEqualTo(1L);
            assertThat(badges.getForumTopics()).isEqualTo(2L);
            assertThat(badges.getComments()).isEqualTo(3L);
            assertThat(badges.getOpenReports()).isEqualTo(4L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cancelsSubmittedTasksWhenExecutorRejectsSubsequentSubmission() {
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        ManageForumUseCase forum = mock(ManageForumUseCase.class);

        AtomicBoolean firstExecuted = new AtomicBoolean(false);
        when(content.countPendingReviews()).thenAnswer(inv -> {
            firstExecuted.set(true);
            return 1L;
        });

        java.util.List<Runnable> queued = new java.util.ArrayList<>();
        AtomicInteger submissions = new AtomicInteger();
        Executor rejectingOnSecond = task -> {
            if (submissions.incrementAndGet() == 1) {
                queued.add(task);
            } else {
                throw new RejectedExecutionException("pool saturated");
            }
        };

        AdminDashboardService service = new AdminDashboardService(
                accounts,
                content,
                Optional.of(forum),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                rejectingOnSecond
        );

        assertThatThrownBy(() -> service.getBadges(false))
                .isInstanceOf(RejectedExecutionException.class);
        assertThat(queued).hasSize(1);
        queued.get(0).run();
        assertThat(firstExecuted.get()).isFalse();
    }

    @Test
    void executorConfigUsesBoundedPoolAndCallerRunsPolicy() {
        AdminBadgeExecutorConfig config = new AdminBadgeExecutorConfig();
        ThreadPoolTaskExecutor executor = config.adminBadgeExecutor(
                AdminBadgeExecutorConfig.DEFAULT_POOL_SIZE,
                AdminBadgeExecutorConfig.DEFAULT_QUEUE_CAPACITY
        );
        try {
            assertThat(executor.getCorePoolSize()).isEqualTo(AdminBadgeExecutorConfig.DEFAULT_POOL_SIZE);
            assertThat(executor.getMaxPoolSize()).isEqualTo(AdminBadgeExecutorConfig.DEFAULT_POOL_SIZE);
            assertThat(executor.getQueueCapacity()).isEqualTo(AdminBadgeExecutorConfig.DEFAULT_QUEUE_CAPACITY);
            assertThat(executor.getThreadNamePrefix()).isEqualTo("admin-badge-");
            assertThat(executor.getThreadPoolExecutor().getRejectedExecutionHandler())
                    .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
        } finally {
            executor.shutdown();
        }
    }

    private static long awaitAll(CountDownLatch latch, long value) {
        latch.countDown();
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("Tasks did not execute concurrently within timeout");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
        return value;
    }
}
