package com.eypasoft.euframe.content.application.query;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/** 标签的对外视图：后台的标签管理、推荐模块的兴趣标签都用它。 */
public final class ContentTagView {
    private ContentTagView() { }

    /** 一个标签的 id 与显示名。 */
    public record TagRef(@JsonSerialize(using = ToStringSerializer.class) long id, String name) { }

    /**
     * 后台标签列表的一行。
     *
     * @param usageCount 挂着它的作品数（不分状态：后台看的是标签用量，不是谁看得见）
     * @param canonical  它是别名时指向的规范标签；本身是规范标签时为 null
     * @param aliasCount 并到它身上的别名个数
     */
    public record TagSummary(@JsonSerialize(using = ToStringSerializer.class) long id, String name, int usageCount, TagRef canonical, int aliasCount) { }

    /**
     * 一次合并的结果。
     *
     * @param movedArticles 原来挂着别名、改挂了规范标签的作品数（本来两个都挂着的也算在内，只是不重复挂）
     */
    public record AliasResult(TagRef alias, TagRef canonical, int movedArticles) { }
}
