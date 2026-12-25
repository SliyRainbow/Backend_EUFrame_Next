package com.eypasoft.euframe.user.theme.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.theme.application.port.out.ThemePersistencePort;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.theme.domain.UserTheme;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Optional;

/**
 * 自己的主题：看、存、停用、删。只动当前用户自己的那一份。
 *
 * <p>保存是整份替换，后保存的为准：主题只有本人在改，两个标签页同时改也只是本人的两次选择。</p>
 */
@Service
public class ThemeService {

    private final ThemePersistencePort themes;
    private final Clock clock;

    @Autowired
    ThemeService(ThemePersistencePort themes) {
        this(themes, Clock.systemUTC());
    }

    ThemeService(ThemePersistencePort themes, Clock clock) {
        this.themes = themes;
        this.clock = clock;
    }

    /** 自己的主题，用没用着都给；还没做过为空。 */
    @Transactional(readOnly = true)
    public Optional<ThemeView> themeOf(long userId) {
        return themes.find(userId).map(ThemeView::of);
    }

    /** 保存并决定用不用它。 */
    @Transactional
    public ThemeView save(long userId, boolean enabled, ThemeSettings settings) {
        if (settings == null) throw new BusinessException(400, "theme.settings_required", "请提交主题设置");
        return ThemeView.of(themes.save(new UserTheme(userId, enabled, settings, clock.instant())));
    }

    /** 删掉自己的主题，回到站点默认的样子。 */
    @Transactional
    public void reset(long userId) {
        themes.delete(userId);
    }

    /** 正在用的主题：没有、或停用着为空。 */
    @Transactional(readOnly = true)
    public Optional<ActiveTheme> activeThemeOf(long userId) {
        return themes.find(userId)
                .filter(UserTheme::enabled)
                .map(theme -> new ActiveTheme(ThemeSettings.SCHEMA_VERSION, theme.settings()));
    }
}
