package com.eypasoft.euframe.content.application.port.out;

import java.util.List;

public interface RichTextSanitizerPort {
    String sanitize(String html);

    /**
     * 已净化正文里的图片。
     *
     * <p>本站上传的插图以 {@code <img src="/api/content/media-assets/{id}/content">} 嵌入，
     * 这些资产必须登记到作品上，读者才有权访问；外站地址（老站 CDN 等）只计入总数，不归本站管理。</p>
     */
    EmbeddedImages embeddedImages(String sanitizedHtml);

    /**
     * 净化正文，并顺带取出纯文本与插图——只解析一遍。
     * 要算字数、建检索文本的正文（小说章节）用它，免得同一段 HTML 连解析三次。
     */
    SanitizedBody sanitizeBody(String html);

    /**
     * @param html      净化后的正文
     * @param plainText 正文的纯文本（块级元素之间以空白分隔）
     * @param images    正文里的图片
     */
    record SanitizedBody(String html, String plainText, EmbeddedImages images) {
        public static final SanitizedBody EMPTY = new SanitizedBody("", "", EmbeddedImages.NONE);
    }

    /**
     * @param count        正文里的图片总数（含外站地址）
     * @param siteAssetIds 其中本站媒体资产的 id，按首次出现的顺序去重
     */
    record EmbeddedImages(int count, List<Long> siteAssetIds) {
        public static final EmbeddedImages NONE = new EmbeddedImages(0, List.of());

        public EmbeddedImages {
            if (count < 0) throw new IllegalArgumentException("image count must not be negative");
            siteAssetIds = List.copyOf(siteAssetIds);
        }
    }
}
