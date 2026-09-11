package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface ForumPollPersistencePort {
    Optional<PollRecord> findByTopicId(long topicId);
    Set<Long> findVotedOptionIds(long pollId, long userId);
    long insertPoll(long topicId, String kind, Instant endAt, List<String> optionLabels);
    /** 草稿编辑替换投票用：连投票记录一起删（草稿不可能有票）。 */
    void deleteByTopicId(long topicId);
    /** 原子写入投票并同步计数；调用前应用层已校验"未投过/未截止/选项合法"。 */
    void vote(long pollId, long userId, List<Long> optionIds);

    record PollOptionRecord(long id, String label, long voteCount) { }

    record PollRecord(
            long id,
            long topicId,
            String kind,
            Instant endAt,
            long voterCount,
            List<PollOptionRecord> options
    ) {
        public PollRecord { options = List.copyOf(options); }
    }
}
