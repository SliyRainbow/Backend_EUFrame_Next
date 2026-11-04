package com.eypasoft.euframe.user.theme.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.UploadedImageUrls;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 主题设置里几类取值的校验。主题只能由这几类值组成，所以用户写不进任何代码：
 * <ul>
 *   <li>颜色只认 {@code #rrggbb}，存成小写；</li>
 *   <li>图片只认两种地址形态（站内媒体资产 {@code /api/content/media-assets/{id}/content} 或 https 绝对地址，
 *       与评价晒图、头像框同一口径，见 {@link UploadedImageUrls}），{@code javascript:}、{@code data:}、
 *       带引号或空白的一律不收；</li>
 *   <li>文字只当文字显示，不许换行等控制字符；</li>
 *   <li>布局条目是前端认得的小写标识，认不得的前端忽略；</li>
 *   <li>快捷入口只能指向站内路径。</li>
 * </ul>
 * 不合规的抛 400，文案直接给用户看。
 */
final class ThemeValues {

    static final int IMAGE_URL_MAX_LENGTH = 500;
    static final int PATH_MAX_LENGTH = 200;

    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern LAYOUT_KEY = Pattern.compile("^[a-z][a-z0-9-]{0,31}$");
    /**
     * 站内路径：以单个 {@code /} 开头（{@code //host} 与 {@code /\host} 会被浏览器当成外站），
     * 后面只有路径、查询串、锚点里常见的字符——没有引号、尖括号、空白与反斜杠。
     */
    private static final Pattern INTERNAL_PATH = Pattern.compile("^/(?![/\\\\])[A-Za-z0-9\\-._~%/?#=&+:@!,;]*$");

    private ThemeValues() {
    }

    /** 必填的颜色；空时用 {@code missingKey} 报。 */
    static String color(String value, String missingKey, String missingMessage) {
        if (value == null || value.isBlank()) throw invalid(missingKey, missingMessage);
        return normalizedColor(value);
    }

    /** 可空的颜色。 */
    static String optionalColor(String value) {
        return value == null || value.isBlank() ? null : normalizedColor(value);
    }

    /** 有界整数；空取默认值。 */
    static int range(Integer value, int min, int max, int fallback, String key, String message) {
        if (value == null) return fallback;
        if (value < min || value > max) throw invalid(key, message);
        return value;
    }

    /** 有界且按步长取值的整数（界面大小 90、95…120）；空取默认值。 */
    static int steppedRange(Integer value, int min, int max, int step, int fallback, String key, String message) {
        int checked = range(value, min, max, fallback, key, message);
        if ((checked - min) % step != 0) throw invalid(key, message);
        return checked;
    }

    /** 选了某一种就必须给出对应的那部分（选了图片背景就要有图）。 */
    static <T> T required(T value, String key, String message) {
        if (value == null) throw invalid(key, message);
        return value;
    }

    /** 一组布局标识：空为空列表，重复的只留第一个，超过上限报错。 */
    static List<String> layoutKeys(List<String> values, int max) {
        if (values == null || values.isEmpty()) return List.of();
        if (values.size() > max) throw invalid("theme.layout_too_many", "布局里的条目太多了");
        Set<String> unique = new LinkedHashSet<>();
        for (String value : values) unique.add(layoutKey(value));
        return List.copyOf(new ArrayList<>(unique));
    }

    /** 可空的布局标识。 */
    static String optionalLayoutKey(String value) {
        return value == null || value.isBlank() ? null : layoutKey(value);
    }

    /** 可空的一行文字：去掉首尾空白，空白即为空。 */
    static String optionalText(String value, int maxLength, String key, String label) {
        if (value == null) return null;
        String text = value.strip();
        if (text.isEmpty()) return null;
        return checkedText(text, maxLength, key, label);
    }

    /** 必填的一行文字。 */
    static String text(String value, int maxLength, String key, String label) {
        String text = value == null ? "" : value.strip();
        if (text.isEmpty()) throw invalid(key, "请填写" + label);
        return checkedText(text, maxLength, key, label);
    }

    /** 可空的本站上传图片地址。 */
    static String optionalImage(String value) {
        if (value == null || value.isBlank()) return null;
        return image(value);
    }

    /** 必填的本站上传图片地址。 */
    static String image(String value) {
        String url = value == null ? "" : value.strip();
        if (url.isEmpty()) throw invalid("theme.image_required", "请上传图片");
        if (url.length() > IMAGE_URL_MAX_LENGTH || !UploadedImageUrls.isAcceptable(url)) {
            throw invalid("theme.image_url_invalid", "图片地址无效，请重新上传");
        }
        return url;
    }

    /** 站内路径。 */
    static String internalPath(String value) {
        String path = value == null ? "" : value.strip();
        if (path.length() > PATH_MAX_LENGTH || !INTERNAL_PATH.matcher(path).matches()) {
            throw invalid("theme.shortcut_path_invalid", "快捷入口只能指向本站的页面，地址以 / 开头");
        }
        return path;
    }

    static BusinessException invalid(String key, String message) {
        return new BusinessException(400, key, message);
    }

    private static String normalizedColor(String value) {
        String color = value.strip();
        if (!HEX_COLOR.matcher(color).matches()) throw invalid("theme.color_invalid", "颜色要写成 #rrggbb");
        return color.toLowerCase(Locale.ROOT);
    }

    private static String layoutKey(String value) {
        if (value == null || !LAYOUT_KEY.matcher(value).matches()) {
            throw invalid("theme.layout_key_invalid", "布局里有认不得的条目");
        }
        return value;
    }

    private static String checkedText(String text, int maxLength, String key, String label) {
        if (text.codePointCount(0, text.length()) > maxLength) {
            throw invalid(key, label + "最多 " + maxLength + " 个字");
        }
        if (text.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid(key, label + "不能包含换行等控制字符");
        }
        return text;
    }
}
