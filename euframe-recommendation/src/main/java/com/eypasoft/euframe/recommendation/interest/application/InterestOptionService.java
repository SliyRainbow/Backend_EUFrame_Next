package com.eypasoft.euframe.recommendation.interest.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestOptionsUseCase;
import com.eypasoft.euframe.recommendation.interest.application.port.out.InterestPort;
import com.eypasoft.euframe.recommendation.interest.application.query.InterestOptionView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 后台维护兴趣引导的选项。存规范标签；展示时再换一次（选项标签之后可能被并成同义词）。 */
@Service
public class InterestOptionService implements ManageInterestOptionsUseCase {
    private final InterestPort interests;
    private final CanonicalTags canonicalTags;

    public InterestOptionService(InterestPort interests, CanonicalTags canonicalTags) {
        this.interests = interests;
        this.canonicalTags = canonicalTags;
    }

    @Override
    @Transactional(readOnly = true)
    public List<InterestOptionView> listOptions() {
        return canonicalTags.inOrder(interests.findOptionTagIds()).stream()
                .map(tag -> new InterestOptionView(tag.id(), tag.name()))
                .toList();
    }

    /** 不影响任何人已经排好的推荐：选项只决定引导里给他看什么。 */
    @Override
    @Transactional
    public List<InterestOptionView> replaceOptions(List<Long> tagIds) {
        List<Long> requested = tagIds == null ? List.of() : tagIds;
        if (requested.size() > MAX_OPTIONS) throw new BusinessException(400, "兴趣选项最多 " + MAX_OPTIONS + " 个");
        interests.replaceOptions(canonicalTags.inOrder(requested).stream().map(tag -> tag.id()).toList());
        return listOptions();
    }
}
