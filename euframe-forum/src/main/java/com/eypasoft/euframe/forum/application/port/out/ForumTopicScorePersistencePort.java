package com.eypasoft.euframe.forum.application.port.out;

/** 帖子评分明细的读写。总分是明细的缓存值，只由 {@link #syncTotal} 重算，不单独累加。 */
public interface ForumTopicScorePersistencePort {

    /** 我对这帖的净分；没打过分返回 0。 */
    int findUserScore(long topicId, long userId);

    /** score 为 0 时删除明细行（约束不允许 0），否则 upsert。 */
    void save(long topicId, long userId, int score);

    /** 按明细重算并写回 forum.topic.score_total，返回新的总分。 */
    int syncTotal(long topicId);

    /** 作者名下所有帖子的评分之和。 */
    long sumByAuthor(long authorId);
}
