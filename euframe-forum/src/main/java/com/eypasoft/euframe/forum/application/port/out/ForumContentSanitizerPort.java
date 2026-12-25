package com.eypasoft.euframe.forum.application.port.out;

/** 富文本入库前的白名单净化、纯文本摘要提取，以及内联隐藏块（div[data-hide]）的读路径处理。 */
public interface ForumContentSanitizerPort {
    String sanitize(String html);
    /** 提取封面和全部正文插图的站内资产标识，包括隐藏块内的图片。 */
    java.util.Set<Long> siteImageIds(String coverImage, String sanitizedHtml);
    String toExcerpt(String html, int maxLength);
    /** 摘要与无权正文用：移除全部隐藏块，防止受限内容泄漏到列表流。 */
    String stripHiddenBlocks(String html);
    /** 详情用：grantedTypes 之外的隐藏块剥掉内容，只留 data-hide-locked 占位供前端渲染引导。 */
    String gateHiddenBlocks(String html, java.util.Set<String> grantedTypes);
    /**
     * 列表预览图：隐藏块之外的正文里，按出现顺序去重后的前 limit 张图片地址。
     * 只收 http(s) 绝对地址与站内相对地址（/ 开头）；隐藏块里的图一张都不能出来。
     */
    java.util.List<String> previewImages(String html, int limit);
}
