package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.UploadedImageUrls;
import com.eypasoft.euframe.user.api.DecorationKind;

/**
 * 一件装扮长什么样。两种装扮各有各的外观，用两个记录表示，种类由记录类型决定。
 *
 * <p>与库里的 {@code ck_catalog_item_look}、{@code ck_catalog_item_image_url}、
 * {@code ck_catalog_item_color} 同口径，改一边要改另一边。</p>
 */
public sealed interface DecorationLook {

    int IMAGE_URL_MAX_LENGTH = 500;
    int TITLE_MAX_LENGTH = 12;

    DecorationKind kind();

    /** 摊平成库表与接口上的三个字段，与种类无关的为空。 */
    default Fields fields() {
        return switch (this) {
            case AvatarFrame frame -> new Fields(frame.imageUrl(), null, null);
            case Title title -> new Fields(null, title.text(), title.color());
        };
    }

    /** 外观摊平后的三个字段：头像框图、头衔文字、颜色。 */
    record Fields(String imageUrl, String titleText, String color) { }

    /**
     * 按种类取管理员填写的外观字段；与种类无关的字段忽略（表单切换种类时残留的值不该挡住保存）。
     */
    static DecorationLook of(DecorationKind kind, String imageUrl, String titleText, String color) {
        if (kind == null) throw invalid("decoration.kind_required", "请选择装扮种类");
        return switch (kind) {
            case AVATAR_FRAME -> new AvatarFrame(imageUrl);
            case USER_TITLE -> new Title(titleText, color);
        };
    }

    /** 头像框：一张正方形透明图，头像占中间，挂件画在外圈。 */
    record AvatarFrame(String imageUrl) implements DecorationLook {
        public AvatarFrame {
            imageUrl = imageUrl == null ? "" : imageUrl.strip();
            if (imageUrl.isEmpty()) throw invalid("decoration.image_required", "请上传头像框图片");
            if (imageUrl.length() > IMAGE_URL_MAX_LENGTH || !UploadedImageUrls.isAcceptable(imageUrl)) {
                throw invalid("decoration.image_url_invalid", "头像框图片地址无效");
            }
        }

        @Override
        public DecorationKind kind() {
            return DecorationKind.AVATAR_FRAME;
        }
    }

    /** 头衔：昵称旁的一枚文字徽章。颜色是色相，深浅两种模式各自按它推出看得清的前景与底色。 */
    record Title(String text, String color) implements DecorationLook {
        public Title {
            text = text == null ? "" : text.strip();
            if (text.isEmpty()) throw invalid("decoration.title_required", "请填写头衔文字");
            if (text.length() > TITLE_MAX_LENGTH) {
                throw invalid("decoration.title_too_long", "头衔最多 " + TITLE_MAX_LENGTH + " 个字");
            }
            if (text.codePoints().anyMatch(Character::isISOControl)) {
                throw invalid("decoration.title_invalid", "头衔不能包含换行等控制字符");
            }
            color = HexColor.normalize(color);
        }

        @Override
        public DecorationKind kind() {
            return DecorationKind.USER_TITLE;
        }
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(400, code, message);
    }
}
