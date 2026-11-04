package com.eypasoft.euframe.interaction.application.port.in;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * 推荐要的互动事实：某人最近赞过、评论过什么；哪些作品被同一批人互动过（物品协同过滤的原料）。
 *
 * <p>「互动」= 点赞，或一条仍然可见的评论。这里只给事实——谁、哪部作品、何时、共同的人数；
 * 怎么把它们换算成兴趣和相似度，是推荐模块的事。</p>
 */
public interface ArticleEngagementQuery {

    /** recentEngagements 单次最多返回的条数。 */
    int MAX_LIMIT = 500;
    /** coEngagements 单次最多接受的种子作品数，以及每个种子最多给出的共现作品数。 */
    int MAX_SEEDS = 100;
    int MAX_PER_SEED = 200;

    /** 该用户最近的点赞与评论，按时间倒序；同一作品评论过多次只算最近一次。 */
    List<Engagement> recentEngagements(long userId, int limit);

    /**
     * 和种子作品有共同互动者的作品，每个种子按共同人数从多到少给前 perSeedLimit 个。
     *
     * <p>所有人数都不含 viewerId 本人：推荐不能拿他自己的行为去证明他自己会喜欢，
     * 离线评估留出他的一部分行为时，也不会从这里漏回去。</p>
     */
    List<CoEngagement> coEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit);

    enum EngagementKind { LIKE, COMMENT }

    record Engagement(long articleId, EngagementKind kind, Instant at) { }

    /**
     * @param sharedEngagers  两部作品共同的互动人数
     * @param seedEngagers    种子作品的互动人数
     * @param articleEngagers 另一部作品的互动人数
     */
    record CoEngagement(long seedArticleId, long articleId, int sharedEngagers, int seedEngagers, int articleEngagers) { }
}
