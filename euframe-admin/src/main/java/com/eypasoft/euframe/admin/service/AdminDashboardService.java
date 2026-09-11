package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Service;

@Service
public class AdminDashboardService {
    private final IdentityAccountDirectory accounts;
    private final ManageContentUseCase content;

    public AdminDashboardService(IdentityAccountDirectory accounts, ManageContentUseCase content) {
        this.accounts = accounts;
        this.content = content;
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
}
