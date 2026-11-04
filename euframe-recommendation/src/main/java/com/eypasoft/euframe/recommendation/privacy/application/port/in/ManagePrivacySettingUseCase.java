package com.eypasoft.euframe.recommendation.privacy.application.port.in;

import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;

/** 查看、修改自己的推荐隐私开关。浏览历史与推荐每次都按这里的当前值行事。 */
public interface ManagePrivacySettingUseCase {

    PrivacySetting settingOf(long userId);

    PrivacySetting update(long userId, PrivacySetting setting);
}
