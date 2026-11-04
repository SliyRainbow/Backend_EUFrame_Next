package com.eypasoft.euframe.recommendation.interest.application.port.in;

import com.eypasoft.euframe.recommendation.interest.application.query.InterestOptionView;

import java.util.List;

/**
 * 后台维护兴趣引导的选项：新用户第一次进首页时可以从里面挑几个感兴趣的。
 * 没有配置任何选项时不弹引导。
 */
public interface ManageInterestOptionsUseCase {

    /** 选项上限：再多用户也挑不过来，引导就成了负担。 */
    int MAX_OPTIONS = 60;

    /** 按展示顺序。 */
    List<InterestOptionView> listOptions();

    /**
     * 整份替换，列表顺序就是展示顺序。不存在的标签忽略；别名换成它的规范标签，重复的只留第一个。
     *
     * @throws com.eypasoft.euframe.common.exception.BusinessException 超过 {@link #MAX_OPTIONS} 个
     */
    List<InterestOptionView> replaceOptions(List<Long> tagIds);
}
