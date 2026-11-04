package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用层测试用的净化器替身：只去掉 script 块，按与 Jsoup 适配器相同的地址形态识别本站插图。
 * 真实的白名单与 URL 策略由 JsoupRichTextSanitizerTest 覆盖。
 */
final class StubRichTextSanitizer implements RichTextSanitizerPort {

    private static final Pattern IMAGE = Pattern.compile("<img\\b[^>]*>");
    private static final Pattern SITE_ASSET = Pattern.compile("src=\"/api/content/media-assets/(\\d+)/content\"");

    @Override
    public String sanitize(String html) {
        return html == null ? "" : html.replaceAll("(?s)<script.*?</script>", "");
    }

    @Override
    public EmbeddedImages embeddedImages(String sanitizedHtml) {
        int count = 0;
        Set<Long> siteAssetIds = new LinkedHashSet<>();
        Matcher image = IMAGE.matcher(sanitizedHtml);
        while (image.find()) {
            count++;
            Matcher asset = SITE_ASSET.matcher(image.group());
            if (asset.find()) siteAssetIds.add(Long.parseLong(asset.group(1)));
        }
        return new EmbeddedImages(count, new ArrayList<>(siteAssetIds));
    }

    /** 纯文本：去掉标签后折叠空白，与 Jsoup 的 text() 同样以空白分隔块 */
    @Override
    public SanitizedBody sanitizeBody(String html) {
        String sanitized = sanitize(html);
        String text = sanitized.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        return new SanitizedBody(sanitized, text, embeddedImages(sanitized));
    }
}
