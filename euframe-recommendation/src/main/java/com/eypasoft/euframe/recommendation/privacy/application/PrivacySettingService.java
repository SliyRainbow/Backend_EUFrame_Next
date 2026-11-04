package com.eypasoft.euframe.recommendation.privacy.application;

import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.application.port.out.PrivacySettingPort;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 关掉开关立刻生效，不需要通知谁：浏览上报每次先查「记不记」，推荐每次先查「个不个性化」。
 * 已排好的推荐会话最多再活 30 分钟，且关掉个性化后不会再被读取。
 */
@Service
public class PrivacySettingService implements ManagePrivacySettingUseCase {
    private final PrivacySettingPort settings;

    public PrivacySettingService(PrivacySettingPort settings) {
        this.settings = settings;
    }

    @Override
    @Transactional(readOnly = true)
    public PrivacySetting settingOf(long userId) {
        return settings.find(userId).orElse(PrivacySetting.DEFAULT);
    }

    @Override
    @Transactional
    public PrivacySetting update(long userId, PrivacySetting setting) {
        Objects.requireNonNull(setting, "setting");
        settings.save(userId, setting);
        return setting;
    }
}
