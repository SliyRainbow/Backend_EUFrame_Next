package com.eypasoft.euframe.user.theme.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.theme.application.port.out.ThemePersistencePort;
import com.eypasoft.euframe.user.theme.domain.ThemePalette;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.theme.domain.UserTheme;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 每人一份主题：整份保存、停用时设置留着但不再生效、删掉即回到站点默认。 */
class ThemeServiceTest {

    private static final long OWNER = 7L;
    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");
    private static final ThemeSettings GREEN = new ThemeSettings(
            new ThemePalette("#2e7d32", null, null, null, null), ThemeSettings.Corners.LARGE, null, 110, null, null, null, null);

    private final InMemoryThemes store = new InMemoryThemes();
    private final ThemeService themes = new ThemeService(store, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void someoneWhoNeverMadeAThemeHasNone() {
        assertThat(themes.themeOf(OWNER)).isEmpty();
        assertThat(themes.activeThemeOf(OWNER)).isEmpty();
    }

    @Test
    void savingReplacesTheWholeThemeAndUsesIt() {
        themes.save(OWNER, true, new ThemeSettings(null, null, null, null, null, null, null, null));

        ThemeView saved = themes.save(OWNER, true, GREEN);

        assertThat(saved).isEqualTo(new ThemeView(true, ThemeSettings.SCHEMA_VERSION, GREEN, NOW));
        assertThat(themes.themeOf(OWNER)).contains(saved);
        assertThat(themes.activeThemeOf(OWNER)).contains(new ActiveTheme(ThemeSettings.SCHEMA_VERSION, GREEN));
    }

    @Test
    void aPausedThemeKeepsItsSettingsButIsNotInUse() {
        themes.save(OWNER, false, GREEN);

        assertThat(themes.themeOf(OWNER)).map(ThemeView::settings).contains(GREEN);
        assertThat(themes.themeOf(OWNER)).map(ThemeView::enabled).contains(false);
        assertThat(themes.activeThemeOf(OWNER)).isEmpty();
    }

    @Test
    void resettingGoesBackToTheSiteDefaultAndIsHarmlessWhenThereIsNothing() {
        themes.save(OWNER, true, GREEN);

        themes.reset(OWNER);
        themes.reset(OWNER);

        assertThat(themes.themeOf(OWNER)).isEmpty();
    }

    @Test
    void settingsAreRequired() {
        assertThatThrownBy(() -> themes.save(OWNER, true, null)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo("theme.settings_required"));
        assertThat(store.rows).isEmpty();
    }

    /** 一人一行的内存版存取。 */
    private static final class InMemoryThemes implements ThemePersistencePort {

        private final Map<Long, UserTheme> rows = new HashMap<>();

        @Override
        public Optional<UserTheme> find(long userId) {
            return Optional.ofNullable(rows.get(userId));
        }

        @Override
        public UserTheme save(UserTheme theme) {
            rows.put(theme.userId(), theme);
            return theme;
        }

        @Override
        public void delete(long userId) {
            rows.remove(userId);
        }
    }
}
