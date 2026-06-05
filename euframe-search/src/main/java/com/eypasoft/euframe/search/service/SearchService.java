package com.eypasoft.euframe.search.service;

import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.repository.ResourceRepository;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 综合搜索业务服务
 * 支持联想词推荐、多维度综合概览以及垂直分类分页检索
 */
@Service
public class SearchService {

    @Autowired
    private ResourceRepository resourceRepository;
    @Autowired
    private UserRepository userRepository;

    /**
     * 获取搜索联想词建议
     * @param keyword 关键词
     * @return 匹配的标题列表
     */
    public List<String> getSuggestions(String keyword) {
        // 联想词通常只需要前 8 条，且仅检索已发布的资源（status=1）
        Pageable pageable = PageRequest.of(0, 8);
        Page<Resource> page = resourceRepository.findByTitleContainingIgnoreCaseAndStatus(keyword, 1, pageable);
        return page.stream().map(Resource::getTitle).collect(Collectors.toList());
    }

    /**
     * 综合搜索概览 (All Tab)
     * 在一个请求中聚合展示视频、音乐、图集和用户的前几项匹配结果
     */
    public SearchResponse searchOverview(String keyword) {
        SearchResponse resp = new SearchResponse();
        Integer publishedStatus = 1;

        Pageable previewPageable = PageRequest.of(0, 8, Sort.by(Sort.Direction.DESC, "likeCount"));

        Page<Resource> videos = resourceRepository.findByTypeAndTitleContainingIgnoreCaseAndStatus("VIDEO", keyword, publishedStatus, previewPageable);
        resp.setVideos(videos.getContent());
        resp.setVideoCount(videos.getTotalElements());

        Page<Resource> musics = resourceRepository.findByTypeAndTitleContainingIgnoreCaseAndStatus("MUSIC", keyword, publishedStatus, previewPageable);
        resp.setMusics(musics.getContent());
        resp.setMusicCount(musics.getTotalElements());

        Page<Resource> galleries = resourceRepository.findByTypeAndTitleContainingIgnoreCaseAndStatus("GALLERY", keyword, publishedStatus, previewPageable);
        resp.setGalleries(galleries.getContent());
        resp.setGalleryCount(galleries.getTotalElements());

        Pageable userPageable = PageRequest.of(0, 8, Sort.by(Sort.Direction.DESC, "id"));
        Page<User> users = userRepository.findByNicknameContainingIgnoreCase(keyword, userPageable);
        resp.setUsers(users.getContent());
        resp.setUserCount(users.getTotalElements());

        return resp;
    }

    /**
     * 垂直领域深度搜索
     * 适配统一渲染架构的分页请求
     */
    public Page<?> searchByType(String keyword, String type, int page, int size) {
        // 垂直搜索默认按创建时间倒序排列
        Sort defaultSort = Sort.by(Sort.Direction.DESC, "createdAt");

        if ("USER".equalsIgnoreCase(type)) {
            Pageable pageable = PageRequest.of(page - 1, size, Sort.by(Sort.Direction.DESC, "id"));
            return userRepository.findByNicknameContainingIgnoreCase(keyword, pageable);
        } else {
            Pageable pageable = PageRequest.of(page - 1, size, defaultSort);
            // 确保类型转为大写并只检索已发布资源
            return resourceRepository.findByTypeAndTitleContainingIgnoreCaseAndStatus(type.toUpperCase(), keyword, 1, pageable);
        }
    }
}