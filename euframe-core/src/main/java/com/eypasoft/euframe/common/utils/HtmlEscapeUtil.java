package com.eypasoft.euframe.common.utils;

/**
 * 私信和弹幕文本的 HTML 实体编码工具。
 *
 * <p>沿用文本传输协议，客户端只解码一次并通过文本节点展示。
 * 本工具不处理富文本结构，富文本须使用对应业务域的净化策略。</p>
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
