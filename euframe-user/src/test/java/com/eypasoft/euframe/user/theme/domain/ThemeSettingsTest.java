package com.eypasoft.euframe.user.theme.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.theme.domain.HomeLayout.Display;
import com.eypasoft.euframe.user.theme.domain.HomeLayout.Feeds;
import com.eypasoft.euframe.user.theme.domain.HomeLayout.Hero;
import com.eypasoft.euframe.user.theme.domain.SidebarLayout.Shortcut;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground.Fit;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground.Gradient;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground.Image;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground.Pattern;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground.Position;
import com.eypasoft.euframe.user.theme.domain.ThemeBackground.Style;
import com.eypasoft.euframe.user.theme.domain.ThemePalette.Contrast;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 主题设置只由选项与有界的数值组成：缺省的部分取默认值，颜色、图片、文字、布局条目、站内路径各按白名单校验，
 * 能拼进样式表或链接里的危险写法一律在这里挡掉。
 */
class ThemeSettingsTest {

    private static final String IMAGE = "/api/content/media-assets/9001/content";

    @Test
    void anEmptyDocumentIsTheSiteDefault() {
        ThemeSettings settings = new ThemeSettings(null, null, null, null, null, null, null, null);

        assertThat(settings.palette()).isNull();
        assertThat(settings.corners()).isEqualTo(ThemeSettings.Corners.MEDIUM);
        assertThat(settings.font()).isEqualTo(ThemeSettings.Font.DEFAULT);
        assertThat(settings.scale()).isEqualTo(ThemeSettings.SCALE_DEFAULT);
        assertThat(settings.background()).isEqualTo(ThemeBackground.PLAIN);
        assertThat(settings.background().showThrough()).isEqualTo(ThemeBackground.SHOW_THROUGH_DEFAULT);
        assertThat(settings.background().blur()).isZero();
        assertThat(settings.sidebar()).isEqualTo(new SidebarLayout(List.of(), List.of(), false, List.of()));
        assertThat(settings.topbar().hidden()).isEmpty();
        assertThat(settings.home().hero()).isEqualTo(new Hero(Display.STANDARD, null, null, null));
        assertThat(settings.home().feeds()).isEqualTo(new Feeds(List.of(), List.of(), null));
        assertThat(settings.home().columns()).isEqualTo(HomeLayout.COLUMNS_DEFAULT);
    }

    @Test
    void colorsAreSixDigitHexKeptInLowerCase() {
        ThemePalette palette = new ThemePalette(" #2E7D32 ", " ", null, "#ABCDEF", null);

        assertThat(palette.primary()).isEqualTo("#2e7d32");
        assertThat(palette.secondary()).isNull();
        assertThat(palette.neutral()).isEqualTo("#abcdef");
        assertThat(palette.contrast()).isEqualTo(Contrast.STANDARD);
        assertRejected(() -> new ThemePalette(null, null, null, null, null), "theme.primary_required");
        for (String color : new String[]{"red", "#fff", "#12345g", "#1234567", "var(--x)", "#000000;}body{x:y"}) {
            assertRejected(() -> new ThemePalette(color, null, null, null, null), "theme.color_invalid");
            assertRejected(() -> new ThemePalette("#000000", null, color, null, null), "theme.color_invalid");
            assertRejected(() -> new Gradient(color, "#ffffff", null), "theme.color_invalid");
        }
    }

    @Test
    void sizesAndAmountsStayWithinTheirRanges() {
        assertThat(withScale(95).scale()).isEqualTo(95);
        for (int scale : new int[]{85, 125, 97}) assertRejected(() -> withScale(scale), "theme.scale_invalid");
        assertRejected(() -> new ThemeBackground(Style.PLAIN, null, null, null, ThemeBackground.SHOW_THROUGH_MAX + 1, null),
                "theme.show_through_invalid");
        assertRejected(() -> new ThemeBackground(Style.PLAIN, null, null, null, -1, null), "theme.show_through_invalid");
        assertRejected(() -> new ThemeBackground(Style.PLAIN, null, null, null, null, ThemeBackground.BLUR_MAX + 1),
                "theme.blur_invalid");
        assertRejected(() -> new Gradient("#000000", "#ffffff", 360), "theme.gradient_angle_invalid");
        assertRejected(() -> new HomeLayout(null, null, HomeLayout.COLUMNS_MAX + 1), "theme.columns_invalid");
        assertRejected(() -> new HomeLayout(null, null, HomeLayout.COLUMNS_MIN - 1), "theme.columns_invalid");
    }

    @Test
    void onlyThePartOfTheChosenBackgroundIsKept() {
        Gradient gradient = new Gradient("#112233", "#445566", null);
        Image image = new Image(IMAGE, null, null);

        ThemeBackground withGradient = new ThemeBackground(Style.GRADIENT, Pattern.DOTS, gradient, image, 40, 8);

        assertThat(withGradient.gradient()).isEqualTo(gradient);
        assertThat(withGradient.gradient().angle()).isEqualTo(Gradient.ANGLE_DEFAULT);
        assertThat(withGradient.pattern()).isNull();
        assertThat(withGradient.image()).isNull();
        assertThat(new ThemeBackground(Style.IMAGE, null, null, image, null, null).image())
                .isEqualTo(new Image(IMAGE, Fit.COVER, Position.CENTER));
        assertRejected(() -> new ThemeBackground(Style.PATTERN, null, gradient, null, null, null), "theme.pattern_required");
        assertRejected(() -> new ThemeBackground(Style.GRADIENT, null, null, null, null, null), "theme.gradient_required");
        assertRejected(() -> new ThemeBackground(Style.IMAGE, null, null, null, null, null), "theme.image_required");
    }

    @Test
    void imagesTakeOnlyTheAddressShapesTheUploadServiceHandsOut() {
        for (String url : new String[]{"javascript:alert(1)", "http://cdn.example.com/a.png", "data:image/png;base64,AAAA",
                "/api/uploads/../secret.png", "//evil.example.com/a.png", "/api/content/media-assets/9002/content\")}body{x:url(\"",
                "https://cdn.example.com/a b.png", "https://cdn.example.com/" + "a".repeat(ThemeValues.IMAGE_URL_MAX_LENGTH)}) {
            assertRejected(() -> new Image(url, null, null), "theme.image_url_invalid");
            assertRejected(() -> new Hero(null, url, null, null), "theme.image_url_invalid");
        }
        assertThat(new Image(" https://cdn.example.com/themes/sky.webp ", Fit.TILE, Position.TOP).url())
                .isEqualTo("https://cdn.example.com/themes/sky.webp");
        assertThat(new Hero(null, " ", null, null).image()).isNull();
    }

    @Test
    void textIsShortSingleLinePlainText() {
        Hero hero = new Hero(Display.COMPACT, null, "  我的小马站  ", " ");

        assertThat(hero.title()).isEqualTo("我的小马站");
        assertThat(hero.subtitle()).isNull();
        assertThat(new Hero(null, null, "<b>粗</b>", null).title()).isEqualTo("<b>粗</b>");
        assertRejected(() -> new Hero(null, null, "字".repeat(Hero.TITLE_MAX_LENGTH + 1), null), "theme.hero_title_invalid");
        assertRejected(() -> new Hero(null, null, "换\n行", null), "theme.hero_title_invalid");
        assertRejected(() -> new Hero(null, null, null, "字".repeat(Hero.SUBTITLE_MAX_LENGTH + 1)),
                "theme.hero_subtitle_invalid");
    }

    @Test
    void layoutEntriesAreLowercaseKeysWithoutDuplicates() {
        SidebarLayout sidebar = new SidebarLayout(List.of("music", "video", "music"), List.of("market"), true, null);

        assertThat(sidebar.order()).containsExactly("music", "video");
        assertThat(sidebar.hidden()).containsExactly("market");
        assertThat(sidebar.collapsed()).isTrue();
        for (String key : new String[]{"Video", "1video", "video game", "<script>", "-x", "a".repeat(33)}) {
            assertRejected(() -> new SidebarLayout(List.of(key), null, null, null), "theme.layout_key_invalid");
            assertRejected(() -> new Feeds(null, null, key), "theme.layout_key_invalid");
        }
        assertRejected(() -> new SidebarLayout(Collections.singletonList(null), null, null, null), "theme.layout_key_invalid");
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i <= SidebarLayout.MAX_ENTRIES; i++) tooMany.add("item-" + i);
        assertRejected(() -> new SidebarLayout(tooMany, null, null, null), "theme.layout_too_many");
        assertRejected(() -> new TopbarLayout(tooMany), "theme.layout_too_many");
    }

    @Test
    void aShortcutLeadsOnlyToAPageOfThisSite() {
        Shortcut board = new Shortcut(" 水区 ", "/community?board=water", "star");

        assertThat(board).isEqualTo(new Shortcut("水区", "/community?board=water", "star"));
        assertThat(new Shortcut("首页", "/", null).icon()).isNull();
        assertThat(new Shortcut("搜索", "/search?q=%E5%B0%8F%E9%A9%AC#top", null).path())
                .isEqualTo("/search?q=%E5%B0%8F%E9%A9%AC#top");
        for (String path : new String[]{"https://evil.example.com", "//evil.example.com", "/\\evil.example.com",
                "javascript:alert(1)", "community", "/a b", "/\"onmouseover=\"x", "/<script>", "/" + "a".repeat(200)}) {
            assertRejected(() -> new Shortcut("入口", path, null), "theme.shortcut_path_invalid");
        }
        assertRejected(() -> new Shortcut(" ", "/", null), "theme.shortcut_label_invalid");
        assertRejected(() -> new Shortcut("字".repeat(Shortcut.LABEL_MAX_LENGTH + 1), "/", null), "theme.shortcut_label_invalid");
        assertRejected(() -> new Shortcut("入口", "/", "Bad Icon"), "theme.layout_key_invalid");
        List<Shortcut> nine = Collections.nCopies(SidebarLayout.MAX_SHORTCUTS + 1, board);
        assertRejected(() -> new SidebarLayout(null, null, null, nine), "theme.shortcut_too_many");
        assertRejected(() -> new SidebarLayout(null, null, null, Collections.singletonList(null)), "theme.shortcut_invalid");
    }

    private static ThemeSettings withScale(int scale) {
        return new ThemeSettings(null, null, null, scale, null, null, null, null);
    }

    private static void assertRejected(Runnable action, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
            assertThat(e.getCode()).isEqualTo(400);
        });
    }
}
