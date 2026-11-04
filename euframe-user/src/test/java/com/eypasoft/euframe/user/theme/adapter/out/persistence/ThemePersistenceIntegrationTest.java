package com.eypasoft.euframe.user.theme.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.theme.domain.HomeLayout;
import com.eypasoft.euframe.user.theme.domain.SidebarLayout;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground;
import com.eypasoft.euframe.user.theme.domain.ThemePalette;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.theme.domain.TopbarLayout;
import com.eypasoft.euframe.user.theme.domain.UserTheme;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 主题在真实 PostgreSQL 上的存取：一人一行、保存整份替换、设置是能原样读回的 jsonb 文档；
 * 读不懂的旧行当作没有主题；表上兜住文档的形状与大小；删账号连主题一起删。
 */
class ThemePersistenceIntegrationTest {

    private static final long OWNER = 9401L;
    private static final Instant FIRST_SAVE = Instant.parse("2026-10-05T08:00:00Z");
    private static final Instant SECOND_SAVE = Instant.parse("2026-10-05T09:30:00Z");

    private final DataSource source = PostgresIntegrationDatabase.dataSource();
    private final JdbcTemplate jdbc = new JdbcTemplate(source);
    private final JdbcThemeStorageAdapter themes =
            new JdbcThemeStorageAdapter(new NamedParameterJdbcTemplate(source), new ObjectMapper());

    @BeforeEach
    void createAccount() {
        jdbc.update("INSERT INTO identity.user_account (id, password, role, status, created_at, updated_at, username,"
                + " version, token_version) VALUES (?, 'x', 'USER', 1, now(), now(), ?, 0, 1)", OWNER, "theme_probe_" + OWNER);
    }

    @AfterEach
    void dropAccount() {
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", OWNER);
    }

    @Test
    void aThemeIsOneRowPerPersonReplacedWholeOnSave() {
        themes.save(new UserTheme(OWNER, true, fullSettings(), FIRST_SAVE));
        ThemeSettings plain = new ThemeSettings(null, ThemeSettings.Corners.SQUARE, null, null, null, null, null, null);

        themes.save(new UserTheme(OWNER, false, plain, SECOND_SAVE));

        assertThat(themes.find(OWNER)).contains(new UserTheme(OWNER, false, plain, SECOND_SAVE));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM theme.user_theme WHERE user_id = ?", Long.class, OWNER))
                .isEqualTo(1);
        // 第一次保存的时刻留在 created_at 上，之后只动 updated_at
        assertThat(jdbc.queryForObject("SELECT created_at FROM theme.user_theme WHERE user_id = ?",
                OffsetDateTime.class, OWNER).toInstant()).isEqualTo(FIRST_SAVE);
    }

    @Test
    void theSettingsAreAJsonbDocumentThatReadsBackUnchanged() {
        ThemeSettings settings = fullSettings();

        themes.save(new UserTheme(OWNER, true, settings, FIRST_SAVE));

        assertThat(themes.find(OWNER)).hasValueSatisfying(theme -> assertThat(theme.settings()).isEqualTo(settings));
        assertThat(jdbc.queryForObject("""
                SELECT data_type FROM information_schema.columns
                WHERE table_schema = 'theme' AND table_name = 'user_theme' AND column_name = 'settings'
                """, String.class)).isEqualTo("jsonb");
        assertThat(jdbc.queryForObject("SELECT settings #>> '{background,image,url}' FROM theme.user_theme WHERE user_id = ?",
                String.class, OWNER)).isEqualTo("/api/content/media-assets/9001/content");
        assertThat(jdbc.queryForObject("SELECT schema_version FROM theme.user_theme WHERE user_id = ?", Integer.class, OWNER))
                .isEqualTo(ThemeSettings.SCHEMA_VERSION);
    }

    @Test
    void aRowThatNoLongerReadsCountsAsNoTheme() {
        jdbc.update("INSERT INTO theme.user_theme (user_id, schema_version, settings)"
                + " VALUES (?, 1, '{\"palette\": {\"primary\": \"url(//evil)\"}}')", OWNER);
        assertThat(themes.find(OWNER)).isEmpty();

        jdbc.update("UPDATE theme.user_theme SET schema_version = 2, settings = '{}' WHERE user_id = ?", OWNER);
        assertThat(themes.find(OWNER)).isEmpty();

        jdbc.update("UPDATE theme.user_theme SET schema_version = 1 WHERE user_id = ?", OWNER);
        assertThat(themes.find(OWNER)).hasValueSatisfying(theme -> assertThat(theme.settings())
                .isEqualTo(new ThemeSettings(null, null, null, null, null, null, null, null)));
    }

    @Test
    void theTableGuardsTheShapeAndSizeOfTheDocument() {
        String insert = "INSERT INTO theme.user_theme (user_id, schema_version, settings) VALUES (?, ?, ?::jsonb)";
        assertThatThrownBy(() -> jdbc.update(insert, OWNER, 1, "[]"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_user_theme_settings");
        assertThatThrownBy(() -> jdbc.update(insert, OWNER, 1, "{\"pad\": \"" + "x".repeat(16_384) + "\"}"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_user_theme_settings");
        assertThatThrownBy(() -> jdbc.update(insert, OWNER, 0, "{}"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_user_theme_schema_version");
    }

    @Test
    void resettingIsHarmlessTwiceAndAnAccountTakesItsThemeWithIt() {
        themes.save(new UserTheme(OWNER, true, fullSettings(), FIRST_SAVE));
        themes.delete(OWNER);
        themes.delete(OWNER);
        assertThat(themes.find(OWNER)).isEmpty();

        themes.save(new UserTheme(OWNER, true, fullSettings(), FIRST_SAVE));
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", OWNER);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM theme.user_theme WHERE user_id = ?", Long.class, OWNER))
                .isZero();
    }

    /** 每一部分都填上的一份设置。 */
    private static ThemeSettings fullSettings() {
        return new ThemeSettings(
                new ThemePalette("#2e7d32", "#5d4037", null, "#eceff1", ThemePalette.Contrast.HIGH),
                ThemeSettings.Corners.LARGE, ThemeSettings.Font.SERIF, 110,
                new ThemeBackground(ThemeBackground.Style.IMAGE, null, null,
                        new ThemeBackground.Image("/api/content/media-assets/9001/content", ThemeBackground.Fit.TILE, ThemeBackground.Position.TOP),
                        45, 12),
                new SidebarLayout(List.of("music", "video"), List.of("market"), true,
                        List.of(new SidebarLayout.Shortcut("水区", "/community?board=water", "star"))),
                new TopbarLayout(List.of("cart")),
                new HomeLayout(new HomeLayout.Hero(HomeLayout.Display.COMPACT, "/api/content/media-assets/9002/content", "我的小马站", null),
                        new HomeLayout.Feeds(List.of("latest", "recommended"), List.of("following"), "latest"), 5));
    }
}
