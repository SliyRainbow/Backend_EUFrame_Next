package com.eypasoft.euframe.config;

import com.eypasoft.euframe.server.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;

import java.io.IOException;

/**
 * 功能模块开关门禁过滤器。
 *
 * <p>按 {@code feature_modules} 配置拦截已停用模块的公开路由前缀（社区论坛、全站搜索、视频剧集弹幕等），
 * 管理后台路径（{@code /api/v1/admin/**}）不受影响，确保停用模块期间仍可在后台治理存量数据。</p>
 */
public class FeatureModuleAccessFilter extends RuntimePolicyFilter {

    private final RuntimeSettingsProvider runtimeSettings;

    public FeatureModuleAccessFilter(RuntimeSettingsProvider runtimeSettings) {
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Override
    protected boolean allowRequest(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response
    ) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        String path = MaintenanceModeFilter.extractPath(request);
        if (path.startsWith("/api/v1/admin/")) {
            return true;
        }

        RuntimeSettingsProvider.FeatureModules modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        if (!modules.community() && ("/api/v1/forum".equals(path) || path.startsWith("/api/v1/forum/") || path.startsWith("/api/v1/me/favorites/topics/"))) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "社区论坛暂未开放");
            return false;
        }
        if (!modules.search() && ("/api/v1/search".equals(path) || path.startsWith("/api/v1/search/"))) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "搜索功能暂未开放");
            return false;
        }
        if (!modules.video() && path.startsWith("/api/v1/content/videos/episodes/")) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "该内容分区暂未开放");
            return false;
        }
        if (!modules.checkin() && "/api/v1/growth/signin".equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "每日签到功能暂未开放");
            return false;
        }
        if (!modules.contentPass() && ("/api/v1/me/pass".equals(path) || path.startsWith("/api/v1/me/pass/"))) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "内容通行证服务暂未开放");
            return false;
        }
        if (!modules.decorations() && (path.startsWith("/api/v1/decorations/")
                || "/api/v1/me/decorations".equals(path)
                || path.startsWith("/api/v1/me/decorations/"))) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "个性装扮功能暂未开放");
            return false;
        }
        if (!modules.userTheme() && "/api/v1/me/theme".equals(path) && !"GET".equalsIgnoreCase(request.getMethod())) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "自定义界面主题功能暂未开放");
            return false;
        }
        if (!modules.messages() && (path.startsWith("/api/v1/messages/conversations")
                || "/api/v1/messages/history".equals(path)
                || "/api/v1/messages/unread".equals(path)
                || (path.startsWith("/api/v1/messages/") && path.endsWith("/recall")))) {
            ApiErrorResponses.write(request, response, FailureReason.MODULE_DISABLED, "站内私信功能暂未开放");
            return false;
        }

        return true;
    }
}
