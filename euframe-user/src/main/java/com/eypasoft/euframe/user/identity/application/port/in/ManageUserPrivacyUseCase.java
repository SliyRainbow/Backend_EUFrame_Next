package com.eypasoft.euframe.user.identity.application.port.in;

import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacyChange;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings;

public interface ManageUserPrivacyUseCase {
    UserPrivacySettings get(long ownerId);
    UserPrivacySettings update(long ownerId, UserPrivacyChange change);
}
