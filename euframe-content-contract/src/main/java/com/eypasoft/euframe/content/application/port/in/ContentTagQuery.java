package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentTagView;

import java.util.Collection;
import java.util.Map;

/**
 * 按 id 读标签，别名换成它的规范标签。
 *
 * <p>给存着标签 id 的其它模块用：推荐里用户选过、屏蔽过的标签，可能在那之后被后台并到了别的标签上——
 * 作品已经都改挂了规范标签，还拿别名去比对就什么也对不上。</p>
 */
public interface ContentTagQuery {

    /** 单次最多查询的标签数；超出部分不查。 */
    int MAX_IDS = 1000;

    /** 请求的 id → 它的规范标签（本身就是规范标签的原样返回）；不存在的 id 不在结果里。 */
    Map<Long, ContentTagView.TagRef> canonicalTags(Collection<Long> tagIds);
}
