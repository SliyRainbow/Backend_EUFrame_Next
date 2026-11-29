package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicScorePersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 帖子评分。
 *
 * <p>每次评分按 ±1 调整用户净分，绝对值上限为 {@link ScoreTopicUseCase#PER_USER_LIMIT}。
 * 净分为零时移除明细。事务内锁定帖子并按明细重算总分，与历史数据重建规则一致。</p>
 *
 * <p>保留迁入的历史自评记录，新增评分只允许评价其他作者的帖子。</p>
 */
@Service
public class ForumTopicScoreService implements ScoreTopicUseCase {

    private final ForumTopicScorePersistencePort scores;
    private final ForumTopicPersistencePort topics;
    private final ForumNotificationPort notifications;
    private final ForumGrowthPort growth;
    private final ForumTopicAccess access;

    public ForumTopicScoreService(ForumTopicScorePersistencePort scores,
                                  ForumTopicPersistencePort topics,
                                  ForumNotificationPort notifications,
                                  ForumGrowthPort growth, ForumTopicAccess access) {
        this.scores = scores;
        this.topics = topics;
        this.notifications = notifications;
        this.growth = growth;
        this.access = access;
    }

    @Override
    @Transactional
    public ScoreState rate(long topicId, Viewer viewer, int delta) {
        if (viewer == null || !viewer.present()) throw new BusinessException(401, "请先登录");
        long userId = viewer.id();
        if (delta != 1 && delta != -1) throw new BusinessException(400, "评分只能一次加或减一分");
        TopicRecord topic = topics.findByIdForUpdate(topicId)
                .filter(record -> "PUBLISHED".equals(record.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        access.requireBoard(topic, viewer);
        if (topic.authorId() == userId) throw new BusinessException(403, "不能给自己的帖子评分");
        BannedAuthorContent.requireInteractive(topic.authorInGoodStanding());

        int mine = scores.findUserScore(topicId, userId);
        int next = mine + delta;
        if (next > PER_USER_LIMIT) throw new BusinessException(400, "已经给这篇帖子加满 " + PER_USER_LIMIT + " 分");
        if (next < -PER_USER_LIMIT) throw new BusinessException(400, "已经给这篇帖子扣满 " + PER_USER_LIMIT + " 分");

        scores.save(topicId, userId, next);
        int total = scores.syncTotal(topicId);
        // 评分是热度公式里权重最高的一项（×10），改完立刻反映到排序上
        topics.syncHotScore(topicId);

        // 只在"由不加分变成加分"这一刻奖励与提醒：连点 +1..+5 不该刷五条通知、发五份积分
        if (mine <= 0 && next > 0) {
            notifyScored(topic, userId);
            growth.fireTask(topic.authorId(), ForumGrowthPort.TASK_TOPIC_SCORED);
        }
        return new ScoreState(total, next);
    }

    @Override
    @Transactional(readOnly = true)
    public long authorTotal(long authorId) {
        return authorId <= 0 ? 0L : scores.sumByAuthor(authorId);
    }

    private void notifyScored(TopicRecord topic, long actorId) {
        notifications.publish(new ForumNotification(
                topic.authorId(), ForumNotificationPort.TYPE_TOPIC_SCORED, actorId, topic.id(),
                Map.of("topicTitle", topic.title()),
                ForumNotificationPort.TYPE_TOPIC_SCORED + ":" + topic.id() + ":" + actorId));
    }
}
