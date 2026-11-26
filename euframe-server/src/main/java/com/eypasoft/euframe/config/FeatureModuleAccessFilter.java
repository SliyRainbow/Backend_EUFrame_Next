package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;

import java.io.IOException;

/**
 * 功能模块开关门禁过滤器。
 *
 * <p>按 {@code feature_modules} 配置拦截已停用模块的公开路由前缀（社区论坛、全站搜索、视频剧集弹幕等），
 * 管理后台路径（{@code /api/admin/**}）不受影响，确保停用模块期间仍可在后台治理存量数据。</p>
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
        if (path.startsWith("/api/admin/")) {
            return true;
        }

        RuntimeSettingsProvider.FeatureModules modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        if (!modules.community() && ("/api/forum".equals(path) || path.startsWith("/api/forum/"))) {
            ApiErrorResponses.write(response, HttpStatus.FORBIDDEN, ApiBusinessCode.MODULE_DISABLED, "社区论坛暂未开放");
            return false;
        }
        if (!modules.search() && ("/api/search".equals(path) || path.startsWith("/api/search/"))) {
            ApiErrorResponses.write(response, HttpStatus.FORBIDDEN, ApiBusinessCode.MODULE_DISABLED, "搜索功能暂未开放");
            return false;
        }
        if (!modules.video() && path.startsWith("/api/content/video-episodes/")) {
            ApiErrorResponses.write(response, HttpStatus.FORBIDDEN, ApiBusinessCode.MODULE_DISABLED, "该内容分区暂未开放");
            return false;
        }

        return true;
    }
}
