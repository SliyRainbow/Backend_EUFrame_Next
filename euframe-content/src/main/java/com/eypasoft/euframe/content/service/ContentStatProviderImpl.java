package com.eypasoft.euframe.content.service;

import com.eypasoft.euframe.content.repository.CommentRepository;
import com.eypasoft.euframe.content.repository.ResourceRepository;
import com.eypasoft.euframe.user.service.ContentStatProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 用户内容统计数据提供者实现
 * 负责聚合用户在内容板块的各项活跃度指标
 */
@Service
public class ContentStatProviderImpl implements ContentStatProvider {

    @Autowired
    private ResourceRepository resourceRepository;
    @Autowired
    private CommentRepository commentRepository;

    @Override
    public Map<String, Long> getUserContentStats(Long userId) {
        Map<String, Long> stats = new HashMap<>();

        // 统计各类已发布的资源数量，1 代表已发布状态 (Published)
        stats.put("videoCount", resourceRepository.countByAuthorIdAndTypeAndStatus(userId, "VIDEO", 1));
        stats.put("musicCount", resourceRepository.countByAuthorIdAndTypeAndStatus(userId, "MUSIC", 1));
        stats.put("galleryCount", resourceRepository.countByAuthorIdAndTypeAndStatus(userId, "GALLERY", 1));
        stats.put("gameCount", resourceRepository.countByAuthorIdAndTypeAndStatus(userId, "GAME", 1));
        stats.put("articleCount", resourceRepository.countByAuthorIdAndTypeAndStatus(userId, "LITERATURE", 1));
        stats.put("postCount", resourceRepository.countByAuthorIdAndTypeAndStatus(userId, "POST", 1));

        // 汇总资源总数
        long totalResources = stats.get("videoCount") + stats.get("musicCount") + stats.get("galleryCount")
                + stats.get("gameCount") + stats.get("articleCount");
        stats.put("resourceCount", totalResources);

        // 统计互动类数据
        stats.put("likeCount", resourceRepository.countTotalLikesByAuthorId(userId));
        stats.put("favoriteCount", resourceRepository.countFavoritesByUserId(userId));
        stats.put("commentCount", commentRepository.countByUserId(userId));

        return stats;
    }
}