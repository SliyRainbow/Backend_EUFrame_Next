package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase;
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
 * 每次点击是 ±1，落到"我对这帖的净分"上，范围 ±{@link ScoreTopicUseCase#PER_USER_LIMIT}；
 * 反向点击先抵消（+3 的人点扣分变 +2），归零就删明细行。帖子总分永远由明细重算，
 * 不做 `score_total = score_total + 1` 这种累加——并发下会飘，而且老库回迁时也需要"从明细重建"。
 *
 * 与老站的一处**刻意不同**：老站允许作者给自己的帖子加分（老库里有 145 条），
 * 我们禁止新的自评。历史数据照迁不误，但声誉数字不该能自己刷。
 */
@Service
public class ForumTopicScoreService implements ScoreTopicUseCase {

    private final ForumTopicScorePersistencePort scores;
    private final ForumTopicPersistencePort topics;
    private final ForumNotificationPort notifications;
    private final ForumGrowthPort growth;

    public ForumTopicScoreService(ForumTopicScorePersistencePort scores,
                                  ForumTopicPersistencePort topics,
                                  ForumNotificationPort notifications,
                                  ForumGrowthPort growth) {
        this.scores = scores;
        this.topics = topics;
        this.notifications = notifications;
        this.growth = growth;
    }

    @Override
    @Transactional
    public ScoreState rate(long topicId, long userId, int delta) {
        if (delta != 1 && delta != -1) throw new BusinessException(400, "评分只能一次加或减一分");
        TopicRecord topic = topics.findById(topicId)
                .filter(record -> "PUBLISHED".equals(record.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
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
