package com.eypasoft.euframe.recommendation.engine.domain;

/**
 * 线性融合排序的权重：各路召回的分数，加上作者亲和度、类型偏好两项个性化特征。
 *
 * <p><b>默认值的依据</b>（2026-09-26 开发库离线评估，RecommendationOfflineEvaluationTest：
 * 155 名正常账号各藏起最近 20% 的正向互动，看前 20 条找回多少）：</p>
 * <pre>
 *   方案                    HitRate@20  Recall@20  NDCG@20  覆盖率
 *   热度（第 1 步）            0.103      0.035     0.022    2.4%
 *   只用兴趣标签               0.219      0.090     0.046   65.9%
 *   只用协同过滤               0.252      0.090     0.057   37.8%
 *   只用标题相近               0.077      0.012     0.011   20.1%
 *   默认融合（本值）           0.290      0.100     0.061   55.5%
 *   默认融合、不用标题相近     0.284      0.099     0.060   55.2%
 *   偏协同过滤                 0.284      0.110     0.066   47.1%
 * </pre>
 * 融合比任何单路都好，是热度的近三倍。偏协同过滤那组 NDCG 略高，但覆盖率少了八个点——大家看到的更趋同；
 * 这点差别在 155 人的样本里接近噪声（两次运行间约 ±0.006），不值得拿多样性去换。评估工具里的坐标上升
 * 搜到的也是这个方向（similar 0.30 → 0.40：NDCG +0.004、覆盖率 −4.4 个点），同样不取。
 *
 * <p>标题相近取 0.10 ~ 0.20 几乎没有差别，比不用略好。它主要补的是离线评估量不出来的一块：刚发布、
 * 还没有共同观众的续集和新一话（藏起来的都是有人赞过的作品）。取中间的 0.15。</p>
 *
 * <p>数据多起来以后重跑评估（有了浏览历史它会自动用上），再对照后台「推荐效果」里各路召回的线上点击率调整。</p>
 */
public record RankingWeights(
        double interest,
        double similar,
        double title,
        double following,
        double trending,
        double fresh,
        double authorAffinity,
        double typeAffinity
) {
    public static final RankingWeights DEFAULT = new RankingWeights(0.35, 0.30, 0.15, 0.20, 0.15, 0.10, 0.10, 0.05);

    /** 负的权重会把一路召回反过来用，NaN 会让排序失去意义：都是配错了，当场拒绝。 */
    public RankingWeights {
        for (double weight : new double[] {interest, similar, title, following, trending, fresh, authorAffinity, typeAffinity}) {
            if (!(weight >= 0) || Double.isInfinite(weight)) {
                throw new IllegalArgumentException("Ranking weights must be finite and non-negative");
            }
        }
    }

    public double of(RecallChannel channel) {
        return switch (channel) {
            case INTEREST -> interest;
            case SIMILAR -> similar;
            case TITLE -> title;
            case FOLLOWING -> following;
            case TRENDING -> trending;
            case FRESH -> fresh;
        };
    }
}
