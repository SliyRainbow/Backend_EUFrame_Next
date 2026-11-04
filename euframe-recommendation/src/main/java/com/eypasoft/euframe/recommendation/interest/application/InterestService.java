package com.eypasoft.euframe.recommendation.interest.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;
import com.eypasoft.euframe.recommendation.interest.application.port.in.DeclaredInterestQuery;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestsUseCase;
import com.eypasoft.euframe.recommendation.interest.application.port.out.InterestPort;
import com.eypasoft.euframe.recommendation.interest.application.query.InterestView;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.shared.application.port.out.RecommendationCachePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 他选的兴趣。存的是规范标签；读的时候再换一次，因为选过的标签可能在那之后被后台并成了同义词。
 *
 * <p>选了又屏蔽的（比如在首页卡片上对这个标签点了「不想看」）按没选算：最新的表态为准，与画像的口径一致
 * （InterestProfileBuilder 里屏蔽优先）。它再被点选时算作新选上，顺带解除屏蔽。</p>
 *
 * <p>引导只在「还没答过、有可选的、开着个性化」时弹：关掉个性化的人选了也用不上，不该再问。</p>
 */
@Service
public class InterestService implements ManageInterestsUseCase, DeclaredInterestQuery {
    private final InterestPort interests;
    private final CanonicalTags canonicalTags;
    private final ManagePrivacySettingUseCase privacy;
    private final ManageRecommendationFeedbackUseCase feedback;
    private final RecommendationCachePort recommendations;
    private final BusinessClock clock;

    public InterestService(InterestPort interests,
                           CanonicalTags canonicalTags,
                           ManagePrivacySettingUseCase privacy,
                           ManageRecommendationFeedbackUseCase feedback,
                           RecommendationCachePort recommendations,
                           BusinessClock clock) {
        this.interests = interests;
        this.canonicalTags = canonicalTags;
        this.privacy = privacy;
        this.feedback = feedback;
        this.recommendations = recommendations;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public InterestView.Overview overview(long userId) {
        List<ContentTagView.TagRef> options = canonicalTags.inOrder(interests.findOptionTagIds());
        List<ContentTagView.TagRef> declared = activeDeclared(userId);
        Set<Long> selected = ids(declared);
        boolean pending = !options.isEmpty()
                && !interests.isOnboardingAnswered(userId)
                && privacy.settingOf(userId).personalizedEnabled();
        return new InterestView.Overview(
                options.stream().map(tag -> new InterestView.Option(tag.id(), tag.name(), selected.contains(tag.id()))).toList(),
                declared, pending);
    }

    @Override
    @Transactional
    public InterestView.Overview declare(long userId, List<Long> tagIds) {
        Set<Long> previous = ids(activeDeclared(userId));
        Set<Long> allowed = new HashSet<>(previous);
        allowed.addAll(ids(canonicalTags.inOrder(interests.findOptionTagIds())));
        List<Long> accepted = canonicalTags.inOrder(tagIds == null ? List.of() : tagIds).stream()
                .map(ContentTagView.TagRef::id)
                .filter(allowed::contains)
                .limit(MAX_DECLARED)
                .toList();

        interests.replaceDeclared(userId, accepted, clock.now());
        interests.markOnboardingAnswered(userId, clock.now());
        List<Long> added = accepted.stream().filter(id -> !previous.contains(id)).toList();
        feedback.unmuteTags(userId, added);
        recommendations.evict(userId);
        return overview(userId);
    }

    @Override
    @Transactional
    public void skipOnboarding(long userId) {
        interests.markOnboardingAnswered(userId, clock.now());
    }

    @Override
    @Transactional
    public void removeDeclared(long userId, long tagId) {
        List<Long> stored = interests.findDeclaredTagIds(userId);
        List<Long> lookup = new ArrayList<>(stored);
        lookup.add(tagId);
        Map<Long, ContentTagView.TagRef> canonical = canonicalTags.of(lookup);
        long target = canonical.containsKey(tagId) ? canonical.get(tagId).id() : tagId;
        // 存着的可能是后来被并掉的别名：按规范标签比对
        List<Long> removed = stored.stream()
                .filter(id -> id == tagId || (canonical.containsKey(id) && canonical.get(id).id() == target))
                .toList();
        if (removed.isEmpty()) return;
        interests.deleteDeclared(userId, removed);
        recommendations.evict(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> declaredTagIds(long userId) {
        return ids(canonicalTags.inOrder(interests.findDeclaredTagIds(userId)));
    }

    /** 选过、且没有在那之后屏蔽的兴趣（规范标签，按选的先后）。 */
    private List<ContentTagView.TagRef> activeDeclared(long userId) {
        List<ContentTagView.TagRef> declared = canonicalTags.inOrder(interests.findDeclaredTagIds(userId));
        if (declared.isEmpty()) return declared;
        Set<Long> muted = feedback.mutedTags(userId).stream().map(RecommendationFeedbackView.MutedTag::id).collect(Collectors.toSet());
        return declared.stream().filter(tag -> !muted.contains(tag.id())).toList();
    }

    private static Set<Long> ids(List<ContentTagView.TagRef> tags) {
        return tags.stream().map(ContentTagView.TagRef::id).collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
