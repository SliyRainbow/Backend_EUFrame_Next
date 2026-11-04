package com.eypasoft.euframe.recommendation.privacy.application.port.out;

import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;

import java.util.Optional;

public interface PrivacySettingPort {

    /** 没保存过设置时为空，由调用方取默认值。 */
    Optional<PrivacySetting> find(long userId);

    void save(long userId, PrivacySetting setting);
}
