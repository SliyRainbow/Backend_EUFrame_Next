package com.eypasoft.euframe.recommendation.interest.application.query;

import com.eypasoft.euframe.content.application.query.ContentTagView;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.List;

/** 兴趣引导与「兴趣标签」页里「你选的」。标签一律是规范标签。 */
public final class InterestView {
    private InterestView() { }

    /** 可以选的一个兴趣，selected 表示他已经选了。 */
    public record Option(@JsonSerialize(using = ToStringSerializer.class) long tagId, String name, boolean selected) { }

    /**
     * @param options           后台配置的可选兴趣，按展示顺序
     * @param declared          他选过的全部兴趣——包括后来不在选项里的，好让他能删掉
     * @param onboardingPending 首页该不该弹兴趣引导：还没答过、有可选的、开着个性化推荐
     */
    public record Overview(List<Option> options, List<ContentTagView.TagRef> declared, boolean onboardingPending) {
        public Overview {
            options = List.copyOf(options);
            declared = List.copyOf(declared);
        }
    }
}
