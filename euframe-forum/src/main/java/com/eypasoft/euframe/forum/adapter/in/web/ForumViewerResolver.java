package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import org.springframework.security.core.Authentication;

/** 将可信认证信息转换为论坛查询语境；不接受请求参数声明的用户或角色。 */
final class ForumViewerResolver {
    private ForumViewerResolver() { }

    static Viewer resolve(AuthenticatedUser user, Authentication authentication) {
        boolean vip = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(role -> "ROLE_VIP".equals(role.getAuthority()));
        return new Viewer(user == null ? null : user.getId(), vip, isSiteWideModerator(authentication));
    }

    static boolean isSiteWideModerator(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(role -> "ROLE_ADMIN".equals(role.getAuthority()) || "ROLE_EDITOR".equals(role.getAuthority()));
    }
}
