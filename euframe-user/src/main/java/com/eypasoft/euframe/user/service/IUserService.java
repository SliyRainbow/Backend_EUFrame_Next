package com.eypasoft.euframe.user.service;

import com.eypasoft.euframe.user.entity.User;

public interface IUserService {
    User findByUsername(String username);

    // 通过 AuthService 实现
    User getById(Long id);

    /**
     * 检查A是否关注了B
     * @param followerId 当前用户ID
     * @param followingId 目标用户ID
     */
    boolean isFollowing(Long followerId, Long followingId);
}
