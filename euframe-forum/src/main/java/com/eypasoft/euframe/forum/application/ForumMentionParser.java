package com.eypasoft.euframe.forum.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从净化后的正文里提取 @ 提及的用户 id。
 *
 * 提及是结构化的：编辑器插入 {@code <span data-mention="123">@昵称</span>}，id 由前端选人时写入。
 * 不做 "@昵称" 纯文本匹配——老库迁移来的用户名里既有中文也有空格（如 "Kraver Solans"、"圣刃"），
 * 纯文本解析既有歧义又漏掉大多数真实用户。
 *
 * 解析出的 id 只是候选，调用方仍需回查用户目录确认存在后才发通知。
 */
final class ForumMentionParser {
    /** 与 JsoupForumContentSanitizer 的白名单一致：净化后 data-mention 必然是纯数字。 */
    private static final Pattern MENTION = Pattern.compile("data-mention=\"(\\d{1,19})\"");
    /** 单条内容最多提及的人数，防止一次 @ 全站刷通知。 */
    static final int MAX_MENTIONS = 10;

    private ForumMentionParser() { }

    /** 按出现顺序去重返回，最多 {@link #MAX_MENTIONS} 个。 */
    static Set<Long> extractUserIds(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isEmpty()) return Set.of();
        Matcher matcher = MENTION.matcher(sanitizedHtml);
        Set<Long> ids = new LinkedHashSet<>();
        while (matcher.find() && ids.size() < MAX_MENTIONS) {
            try {
                long id = Long.parseLong(matcher.group(1));
                if (id > 0) ids.add(id);
            } catch (NumberFormatException ignored) {
                // 超出 long 范围的脏数据直接跳过
            }
        }
        return ids;
    }
}
