package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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
}
