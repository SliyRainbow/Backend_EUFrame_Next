package com.eypasoft.euframe.user.identity.application.privacy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.UserPrivacyPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserPrivacyService implements ManageUserPrivacyUseCase {
    private final UserPrivacyPersistencePort settings;

    public UserPrivacyService(UserPrivacyPersistencePort settings) { this.settings = settings; }

    @Override
    @Transactional(readOnly = true)
    public UserPrivacySettings get(long ownerId) {
        if (ownerId <= 0) throw new BusinessException(401, "请先登录");
        return settings.find(ownerId).orElseThrow(() -> new BusinessException(404, "用户不存在"));
    }

    @Override
    @Transactional
    public UserPrivacySettings update(long ownerId, UserPrivacyChange change) {
        if (ownerId <= 0) throw new BusinessException(401, "请先登录");
        if (change == null || change.isEmpty()) throw new BusinessException(400, "请选择需要修改的隐私设置");
        if (settings.find(ownerId).isEmpty()) throw new BusinessException(404, "用户不存在");
        settings.update(ownerId, change);
        return settings.find(ownerId).orElseThrow(() -> new BusinessException(404, "用户不存在"));
    }
}
