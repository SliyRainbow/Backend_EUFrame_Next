package com.eypasoft.euframe.recommendation.shared.application.port.out;

/**
 * 他已经排好、暂存着的推荐（会话）。输入一变就该作废重排：本模块里的浏览历史、不感兴趣、选的兴趣，
 * 以及别的模块里的点赞、评论、收藏、关注（经组合根的 RecommendationSignalAdapter 转过来）。
 *
 * <p>放在各输入所在的包之外：推荐引擎读这些输入，输入这边又要通知引擎作废——两边都依赖这个端口，
 * 包之间就不成环（引擎 → 输入，输入 → 本端口 ← 引擎的缓存适配器）。</p>
 */
public interface RecommendationCachePort {

    /**
     * 作废他暂存的推荐。在事务里调用时等提交之后才作废：提交前作废，并发的请求可能读着旧输入又排一份存回去。
     * 作废失败只记告警——最坏是旧推荐多留到过期（30 分钟），不该让用户的操作跟着失败。
     */
    void evict(long userId);
}
