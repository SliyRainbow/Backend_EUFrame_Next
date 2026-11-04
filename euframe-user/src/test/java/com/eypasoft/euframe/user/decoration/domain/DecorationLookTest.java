package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.DecorationKind;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 装扮外观：每种只认自己那几个字段、按库里 CHECK 的口径校验，颜色统一成小写 #rrggbb。
 */
class DecorationLookTest {

    @Test
    void eachKindTakesOnlyItsOwnFieldsAndFlattensBack() {
        DecorationLook frame = DecorationLook.of(DecorationKind.AVATAR_FRAME,
                " /api/content/media-assets/9001/content ", "残留的头衔", "#FFFFFF");
        assertThat(frame).isEqualTo(new DecorationLook.AvatarFrame("/api/content/media-assets/9001/content"));
        assertThat(frame.fields()).isEqualTo(new DecorationLook.Fields("/api/content/media-assets/9001/content", null, null));

        DecorationLook title = DecorationLook.of(DecorationKind.USER_TITLE, "https://cdn.example.com/x.png", " 元老 ", "#C27C00");
        assertThat(title.kind()).isEqualTo(DecorationKind.USER_TITLE);
        assertThat(title.fields()).isEqualTo(new DecorationLook.Fields(null, "元老", "#c27c00"));
    }

    @Test
    void anAvatarFrameNeedsAnImageThisSiteCouldHaveUploaded() {
        assertRejected(() -> new DecorationLook.AvatarFrame(" "), "decoration.image_required");
        for (String url : new String[]{"http://cdn.example.com/a.png", "javascript:alert(1)",
                "data:image/png;base64,AAAA", "/api/uploads/../secret.png", "https://cdn.example.com/"
                + "a".repeat(DecorationLook.IMAGE_URL_MAX_LENGTH)}) {
            assertRejected(() -> new DecorationLook.AvatarFrame(url), "decoration.image_url_invalid");
        }
        assertThat(new DecorationLook.AvatarFrame("https://cdn.example.com/frames/a.webp").imageUrl())
                .isEqualTo("https://cdn.example.com/frames/a.webp");
    }

    @Test
    void aTitleIsAShortSingleLineWithAColor() {
        assertRejected(() -> new DecorationLook.Title("  ", "#123456"), "decoration.title_required");
        assertRejected(() -> new DecorationLook.Title("一".repeat(DecorationLook.TITLE_MAX_LENGTH + 1), "#123456"),
                "decoration.title_too_long");
        assertRejected(() -> new DecorationLook.Title("元\n老", "#123456"), "decoration.title_invalid");
        assertThat(new DecorationLook.Title("一".repeat(DecorationLook.TITLE_MAX_LENGTH), "#123456").text())
                .hasSize(DecorationLook.TITLE_MAX_LENGTH);
    }

    @Test
    void colorsAreSixDigitHexOnly() {
        for (String color : new String[]{null, "", "red", "#fff", "#12345g", "123456", "#1234567"}) {
            assertRejected(() -> new DecorationLook.Title("元老", color), "decoration.color_invalid");
        }
        assertThat(new DecorationLook.Title("元老", " #A1b2C3 ").color()).isEqualTo("#a1b2c3");
    }

    @Test
    void aKindMustBeChosen() {
        assertRejected(() -> DecorationLook.of(null, null, null, "#123456"), "decoration.kind_required");
    }

    private static void assertRejected(Runnable action, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getCode()).isEqualTo(400);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
