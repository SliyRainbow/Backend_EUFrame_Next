package com.eypasoft.euframe.common.utils;

/**
 * 极简 HTML 转义工具，用于"用户输入文本即将被前端用 v-html / innerHTML 渲染"的场景。
 *
 * 不做完整的 HTML sanitize（如 jsoup Whitelist）的原因：
 *   1. 弹幕 / 私信 / 评论这类文本，前端正确做法就是只用 {{ }} 渲染，不应该走 v-html；
 *      转义只是给"前端某天误用 v-html"加一道兜底。
 *   2. 引入 jsoup 会增加 1MB 左右 jar 体积，对当前业务过重。
 *   3. 真要 markdown / 富文本，应该专门封 sanitize 流程，本工具不替代它。
 *
 * 用法：调用方在写入 DB / 广播 STOMP 帧之前对用户文本执行 {@link #escape(String)}。
 * 字段名最好保持不变，前端无感。
 */
public final class HtmlEscapeUtil {

    private HtmlEscapeUtil() {}

    /**
     * 转义 HTML 关键字符。null 原样返回，便于在链路中无条件调用。
     * 顺序：先 & 后其它，避免把 &lt; 再二次转成 &amp;lt;。
     */
    public static String escape(String s) {
        if (s == null || s.isEmpty()) return s;
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
