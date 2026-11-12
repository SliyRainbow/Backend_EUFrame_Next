package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacyChange;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings;
import java.util.Optional;

public interface UserPrivacyPersistencePort {
    Optional<UserPrivacySettings> find(long ownerId);
    void update(long ownerId, UserPrivacyChange change);
}
