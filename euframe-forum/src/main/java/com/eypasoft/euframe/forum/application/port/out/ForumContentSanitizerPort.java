package com.eypasoft.euframe.forum.application.port.out;

/** 富文本入库前的白名单净化、纯文本摘要提取，以及内联隐藏块（div[data-hide]）的读路径处理。 */
public interface ForumContentSanitizerPort {
    String sanitize(String html);
    String toExcerpt(String html, int maxLength);
    /** 摘要与无权正文用：移除全部隐藏块，防止受限内容泄漏到列表流。 */
    String stripHiddenBlocks(String html);
    /** 详情用：grantedTypes 之外的隐藏块剥掉内容，只留 data-hide-locked 占位供前端渲染引导。 */
    String gateHiddenBlocks(String html, java.util.Set<String> grantedTypes);
}
