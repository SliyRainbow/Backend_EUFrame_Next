package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 分级门禁的唯一判定实现。规则见 {@link GetViewerContentRatingUseCase} 的契约说明。
 *
 * <p>配置字符串在这里统一解析：非法值按「缺省档」处理而不是放大权限——
 * 门禁的失败方向必须是收紧。</p>
 */
@Service
public class ViewerContentRatingService implements GetViewerContentRatingUseCase {

    static final ContentRating GUEST_FALLBACK = ContentRating.GENERAL;
    static final ContentRating MEMBER_FALLBACK = ContentRating.TEEN;

    private final RuntimeSettingsProvider settings;
    private final ViewerAccessPassPort passes;

    public ViewerContentRatingService(RuntimeSettingsProvider settings, ViewerAccessPassPort passes) {
        this.settings = settings;
        this.passes = passes;
    }

    @Override
    @Transactional(readOnly = true)
    public ContentRating viewerRating(AuthenticatedAccount viewer) {
        if (viewer == null || viewer.getId() == null) {
            return ContentRating.parse(settings.guestViewerRating()).orElse(GUEST_FALLBACK);
        }
        // 审核职责需要看到全部内容；与 MediaAssetContentController 的版主判定同一组角色
        String role = viewer.getRole();
        if ("ADMIN".equals(role) || "EDITOR".equals(role)) return ContentRating.ADULT;

        ContentRating base = ContentRating.parse(settings.defaultViewerRating()).orElse(MEMBER_FALLBACK);
        ContentRating pass = passes.activePassRating(viewer.getId()).orElse(null);
        return pass != null && pass.ordinal() > base.ordinal() ? pass : base;
    }
}
