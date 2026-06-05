package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.content.repository.ResourceRepository;
import com.eypasoft.euframe.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AdminDashboardService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    // 假设数据库中 status=0 代表待审核
    private static final int STATUS_PENDING = 0;

    public AdminDTO.DashboardStats getStats() {
        // 1. 统计总用户数
        long userCount = userRepository.count();

        // 2. 统计总内容数
        long contentCount = resourceRepository.count();

        // 3. 统计待审核内容数
        long pendingCount = resourceRepository.countByStatus(STATUS_PENDING);

        return new AdminDTO.DashboardStats(userCount, contentCount, pendingCount);
    }
}
