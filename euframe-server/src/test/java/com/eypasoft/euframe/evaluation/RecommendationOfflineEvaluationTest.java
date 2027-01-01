package com.eypasoft.euframe.evaluation;

import org.mockito.Mockito;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentRecommendationReader;
import com.eypasoft.euframe.content.application.query.ContentRecommendationQueryService;
import com.eypasoft.euframe.content.api.query.ScoredContent;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.engagement.interaction.adapter.out.persistence.JdbcEngagementSignalAdapter;
import com.eypasoft.euframe.engagement.interaction.application.ArticleEngagementQueryService;
import com.eypasoft.euframe.recommendation.engine.application.CandidateRecall;
import com.eypasoft.euframe.recommendation.engine.application.RecommendationPipeline;
import com.eypasoft.euframe.recommendation.engine.domain.Interaction;
import com.eypasoft.euframe.recommendation.engine.domain.InteractionKind;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.history.adapter.out.persistence.JdbcViewHistoryAdapter;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery;
import com.eypasoft.euframe.user.api.AccountStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 推荐的离线评估与权重校准：在开发库的真实行为上比较几种排序方案，用数据定权重，而不是凭感觉。
 *
 * <p><b>方法</b>（时间序留出法）：每个至少有 {@value #MIN_ARTICLES} 部正向互动作品（点赞、收藏、评论）的用户，
 * 按最近互动时间把最新的 20% 作品藏起来，只拿其余的去推荐，看前 {@value #K} 条里找回了多少。
 * 只评估正常账号：推荐是给能登录的人看的；系统占位账号不是人，封禁账号不会再来看推荐。指标：</p>
 * <ul>
 *   <li>HitRate@K：至少找回一部的用户占比；</li>
 *   <li>Recall@K：藏起来的作品平均被找回的比例；</li>
 *   <li>NDCG@K：找回的排得越靠前越好（1/log₂(名次+1) 折损）；</li>
 *   <li>覆盖率：所有人的推荐合起来覆盖了全站公开作品的多大比例（太低说明大家看到的都一样）。</li>
 * </ul>
 *
 * <p><b>浏览</b>：浏览历史有数据时也当训练输入（和线上一样是较弱的信号），但只用留出时刻之前、且不是藏起来那几部的——
 * 否则等于把答案告诉了它。浏览不当作要找回的目标：点开不等于喜欢。</p>
 *
 * <p><b>防泄漏</b>：协同过滤的共现统计排除被评估者本人的全部互动，藏起来的那部分不会经由共现漏回来；
 * 热度键里含他那一两个赞，影响可忽略。评估按 ADULT 分级取作品：衡量的是排序本身，不让分级门禁把命中挡掉。</p>
 *
 * <p><b>校准</b>：召回、补特征与权重无关，每人只算一次（{@link RecommendationPipeline#candidates}），
 * 各方案与权重搜索只重跑排序这一段。搜索是坐标上升：每轮对每个权重试 ±{@value #STEP}，NDCG 变好、
 * 覆盖率又不低于默认权重的 {@value #COVERAGE_FLOOR} 倍才接受，直到一轮下来没有改进——多样性是底线，
 * 不拿它换准确率。搜到的权重只是建议：样本小的时候差别多在噪声以内（两次运行间约 ±0.006），
 * 改默认值之前先看提升是否明显大于噪声。线上还有各路召回的点击率（后台「推荐效果」）可以对照。</p>
 *
 * <p>只读：连接设为只读事务。平时不运行（读开发库，不是回归测试）：</p>
 * <pre>
 *   EUFRAME_DB_URL=… EUFRAME_DB_USERNAME=… EUFRAME_DB_PASSWORD=… \
 *   mvn test -pl euframe-server -am -Dtest=RecommendationOfflineEvaluationTest \
 *       -Deuframe.evaluate.recommendation=true -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 * 结果写到 {@code euframe-server/target/recommendation-evaluation.md}。
 */
@EnabledIfSystemProperty(named = "euframe.evaluate.recommendation", matches = "true",
        disabledReason = "读开发库的离线评估工具，手动运行")
class RecommendationOfflineEvaluationTest {
    static final int K = 20;
    static final double HOLDOUT_SHARE = 0.2;
    static final int MIN_ARTICLES = 5;
    static final double STEP = 0.05;
    static final double COVERAGE_FLOOR = 0.9;
    static final int MAX_ROUNDS = 10;
    private static final ContentRating RATING = ContentRating.ADULT;
    private static final long SEED = 1;
    private static final String[] WEIGHT_NAMES = {
            "interest", "similar", "title", "following", "trending", "fresh", "authorAffinity", "typeAffinity"};

    @Test
    void compareRankingStrategiesOnHeldOutInteractions() throws IOException, SQLException {
        // 复用一条连接：没有连接池时每条查询都新建连接（约 30ms），耗时一栏就量不出查询本身的成本
        SingleConnectionDataSource connection = new SingleConnectionDataSource(readOnlyDevelopmentDatabase().getConnection(), true);
        NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(connection);
        var content = new ContentRecommendationQueryService(new JdbcContentRecommendationReader(jdbc,
                new com.eypasoft.euframe.user.growth.application.BusinessTimeProvider("Asia/Shanghai"), Mockito.mock(ContentAccessPolicy.class)));
        var engagement = new ArticleEngagementQueryService(new JdbcEngagementSignalAdapter(jdbc));
        var history = new JdbcViewHistoryAdapter(jdbc);
        CoViewQuery coViews = (seeds, viewerId, perSeed) -> history.findCoViews(seeds, viewerId, 500, 200, perSeed);
        var pipeline = new RecommendationPipeline(content, new CandidateRecall(content, engagement, coViews));
        Instant now = Instant.now();

        Set<Long> visible = new HashSet<>(content.features(allPublicArticleIds(jdbc), RATING).keySet());
        Map<Long, List<Interaction>> views = views(jdbc);
        List<Split> splits = split(positiveInteractions(jdbc), views, visible);
        long recallStarted = System.nanoTime();
        List<Prepared> prepared = splits.stream()
                .map(split -> new Prepared(split, pipeline.candidates(split.training, RATING, now)))
                .toList();
        double recallMillis = (System.nanoTime() - recallStarted) / 1e6 / splits.size();

        RankingWeights defaults = RankingWeights.DEFAULT;
        Map<String, Function<Prepared, List<Long>>> strategies = new LinkedHashMap<>();
        strategies.put("热度（第 1 步首页口径）", subject -> trending(content, subject.split.training));
        strategies.put("只用兴趣标签", ranking(pipeline, weights(1, 0, 0, 0, 0, 0, 0, 0)));
        strategies.put("只用协同过滤", ranking(pipeline, weights(0, 1, 0, 0, 0, 0, 0, 0)));
        strategies.put("只用标题相近", ranking(pipeline, weights(0, 0, 1, 0, 0, 0, 0, 0)));
        Function<Prepared, List<Long>> byDefault = ranking(pipeline, defaults);
        strategies.put("融合：默认权重", byDefault);
        for (double title : new double[] {0, 0.05, 0.10, 0.20, 0.25}) {
            strategies.put(String.format("融合：标题相近 %.2f", title), ranking(pipeline, with(defaults, 2, title)));
        }
        strategies.put("融合：偏协同过滤", ranking(pipeline,
                weights(0.25, 0.45, defaults.title(), 0.20, 0.10, 0.05, 0.10, 0.05)));
        strategies.put("融合：偏兴趣标签", ranking(pipeline,
                weights(0.50, 0.20, defaults.title(), 0.20, 0.10, 0.05, 0.10, 0.05)));
        strategies.put("融合：偏热度", ranking(pipeline,
                weights(0.30, 0.25, defaults.title(), 0.20, 0.30, 0.10, 0.10, 0.05)));

        StringBuilder report = new StringBuilder()
                .append("# 推荐离线评估\n\n")
                .append("- 评估用户：").append(splits.size()).append(" 人（正常账号，正向互动作品 ≥ ").append(MIN_ARTICLES).append(" 部）\n")
                .append("- 平均每人藏起：").append(String.format("%.1f", splits.stream().mapToInt(s -> s.heldOut.size()).average().orElse(0)))
                .append(" 部；全站公开作品 ").append(visible.size()).append(" 部；K = ").append(K).append("\n")
                .append("- 训练输入里的浏览：").append(splits.stream().mapToLong(s -> s.viewsUsed).sum())
                .append(" 条（库里共 ").append(views.values().stream().mapToInt(List::size).sum()).append(" 条浏览历史）\n")
                .append("- 召回与补特征每人平均 ").append(String.format("%.0f", recallMillis)).append(" ms（只算一次，各方案共用）\n\n")
                .append("| 方案 | HitRate@").append(K).append(" | Recall@").append(K).append(" | NDCG@").append(K)
                .append(" | 覆盖率 | 排序耗时 |\n|---|---|---|---|---|---|\n");
        Metrics baseline = null;
        for (var strategy : strategies.entrySet()) {
            Metrics metrics = evaluate(prepared, strategy.getValue(), visible.size());
            if (strategy.getValue() == byDefault) baseline = metrics;
            report.append(row(strategy.getKey(), metrics));
        }

        Calibration calibration = calibrate(pipeline, prepared, visible.size(), baseline);
        report.append("\n## 权重校准（坐标上升，步长 ").append(STEP).append("，覆盖率不低于默认的 ")
                .append((int) (COVERAGE_FLOOR * 100)).append("%）\n\n")
                .append("试了 ").append(calibration.evaluated).append(" 组权重。\n\n")
                .append("| 方案 | HitRate@").append(K).append(" | Recall@").append(K).append(" | NDCG@").append(K)
                .append(" | 覆盖率 | 排序耗时 |\n|---|---|---|---|---|---|\n")
                .append(row("默认权重", baseline))
                .append(row("搜到的权重", calibration.metrics))
                .append("\n搜到的权重：").append(describe(calibration.weights)).append("\n");
        connection.destroy();
        Path output = Path.of("target", "recommendation-evaluation.md");
        Files.writeString(output, report, StandardCharsets.UTF_8);
        System.out.println(report);
    }

    private static Function<Prepared, List<Long>> ranking(RecommendationPipeline pipeline, RankingWeights weights) {
        return subject -> pipeline.rank(subject.candidates, SEED, Set.of(), K, weights).stream()
                .map(RecommendedArticle::articleId)
                .toList();
    }

    private static List<Long> trending(ContentRecommendationQueryService content, UserSignals signals) {
        Set<Long> touched = signals.touchedArticleIds();
        return content.trending(RATING, K + touched.size()).stream()
                .map(ScoredContent::articleId)
                .filter(id -> !touched.contains(id))
                .limit(K)
                .toList();
    }

    /** 坐标上升，见类注释。权重取两位小数，报告里读得清楚，也免得浮点误差把同一组当成新的。 */
    private static Calibration calibrate(RecommendationPipeline pipeline, List<Prepared> prepared, int catalogueSize,
                                         Metrics baseline) {
        double[] best = components(RankingWeights.DEFAULT);
        Metrics bestMetrics = baseline;
        int evaluated = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            boolean improved = false;
            for (int index = 0; index < best.length; index++) {
                for (double delta : new double[] {STEP, -STEP}) {
                    double[] candidate = best.clone();
                    candidate[index] = Math.max(0, Math.round((candidate[index] + delta) * 100) / 100.0);
                    if (candidate[index] == best[index]) continue;
                    Metrics metrics = evaluate(prepared, ranking(pipeline, weights(candidate)), catalogueSize);
                    evaluated++;
                    if (metrics.ndcg > bestMetrics.ndcg && metrics.coverage >= baseline.coverage * COVERAGE_FLOOR) {
                        best = candidate;
                        bestMetrics = metrics;
                        improved = true;
                    }
                }
            }
            if (!improved) break;
        }
        return new Calibration(weights(best), bestMetrics, evaluated);
    }

    private static Metrics evaluate(List<Prepared> prepared, Function<Prepared, List<Long>> strategy, int catalogueSize) {
        double hits = 0, recall = 0, ndcg = 0;
        Set<Long> recommended = new HashSet<>();
        long started = System.nanoTime();
        for (Prepared subject : prepared) {
            Split split = subject.split;
            List<Long> recommendations = strategy.apply(subject);
            recommended.addAll(recommendations);
            int found = 0;
            double dcg = 0;
            for (int rank = 0; rank < Math.min(K, recommendations.size()); rank++) {
                if (split.heldOut.contains(recommendations.get(rank))) {
                    found++;
                    dcg += 1 / log2(rank + 2);
                }
            }
            double idcg = 0;
            for (int rank = 0; rank < Math.min(K, split.heldOut.size()); rank++) idcg += 1 / log2(rank + 2);
            if (found > 0) hits++;
            recall += (double) found / split.heldOut.size();
            ndcg += dcg / idcg;
        }
        double users = prepared.size();
        return new Metrics(hits / users, recall / users, ndcg / users, (double) recommended.size() / catalogueSize,
                (System.nanoTime() - started) / 1e6 / users);
    }

    private static String row(String name, Metrics metrics) {
        return String.format("| %s | %.3f | %.3f | %.3f | %.1f%% | %.1f ms |%n", name,
                metrics.hitRate, metrics.recall, metrics.ndcg, metrics.coverage * 100, metrics.millisPerUser);
    }

    private static double log2(double value) {
        return Math.log(value) / Math.log(2);
    }

    /**
     * 按作品聚合每人的正向互动，按最近一次互动时间把最新的 20% 作品留出；留出的只算现在还看得到的。
     * 浏览只用留出时刻（藏起来的里最早的那次互动）之前的、且不是藏起来那几部的。
     */
    private static List<Split> split(Map<Long, List<Interaction>> byUser, Map<Long, List<Interaction>> viewsByUser,
                                     Set<Long> visible) {
        List<Split> splits = new ArrayList<>();
        byUser.forEach((userId, interactions) -> {
            Map<Long, Instant> latest = new HashMap<>();
            interactions.forEach(interaction -> latest.merge(interaction.articleId(), interaction.at(),
                    (left, right) -> left.isAfter(right) ? left : right));
            if (latest.size() < MIN_ARTICLES) return;
            List<Long> byTime = latest.entrySet().stream()
                    .sorted(Map.Entry.<Long, Instant>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                    .map(Map.Entry::getKey)
                    .toList();
            int holdout = Math.max(1, (int) Math.round(byTime.size() * HOLDOUT_SHARE));
            Set<Long> hidden = new HashSet<>(byTime.subList(byTime.size() - holdout, byTime.size()));
            Instant cutoff = latest.get(byTime.get(byTime.size() - holdout));
            List<Interaction> training = new ArrayList<>(interactions.stream()
                    .filter(interaction -> !hidden.contains(interaction.articleId()))
                    .toList());
            List<Interaction> views = viewsByUser.getOrDefault(userId, List.of()).stream()
                    .filter(view -> !hidden.contains(view.articleId()) && view.at().isBefore(cutoff))
                    .toList();
            training.addAll(views);
            Set<Long> heldOut = new HashSet<>(hidden);
            heldOut.retainAll(visible);
            if (!heldOut.isEmpty()) {
                splits.add(new Split(new UserSignals(userId, training, Set.of()), heldOut, views.size()));
            }
        });
        splits.sort(Comparator.comparingLong(split -> split.training.userId()));
        return splits;
    }

    /** 评估工具直接读三张事实表（生产代码经契约读，这里只是离线统计）。只要正常账号的。 */
    private static Map<Long, List<Interaction>> positiveInteractions(NamedParameterJdbcTemplate jdbc) {
        Map<Long, List<Interaction>> byUser = new HashMap<>();
        jdbc.getJdbcTemplate().query("""
                SELECT r.user_id, r.article_id, 'LIKE' AS kind, r.created_at FROM interaction.article_reaction r
                JOIN identity.user_account account ON account.id = r.user_id AND account.status = %1$d
                WHERE r.reaction_type = 'LIKE'
                UNION ALL
                SELECT c.owner_id, ca.article_id, 'FAVORITE', ca.created_at
                FROM collection.collection_article ca JOIN collection.user_collection c ON c.id = ca.collection_id
                JOIN identity.user_account account ON account.id = c.owner_id AND account.status = %1$d
                UNION ALL
                SELECT cm.user_id, cm.article_id, 'COMMENT', max(cm.created_at) FROM interaction.comment cm
                JOIN identity.user_account account ON account.id = cm.user_id AND account.status = %1$d
                WHERE cm.status = 'VISIBLE' GROUP BY cm.user_id, cm.article_id
                """.formatted(AccountStatus.ACTIVE.code()), rs -> {
            byUser.computeIfAbsent(rs.getLong("user_id"), ignored -> new ArrayList<>()).add(Interaction.of(
                    rs.getLong("article_id"), InteractionKind.valueOf(rs.getString("kind")),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant()));
        });
        return byUser;
    }

    private static Map<Long, List<Interaction>> views(NamedParameterJdbcTemplate jdbc) {
        Map<Long, List<Interaction>> byUser = new HashMap<>();
        jdbc.getJdbcTemplate().query("""
                SELECT v.user_id, v.article_id, v.last_viewed_at, v.view_days FROM recommendation.view_history v
                JOIN identity.user_account account ON account.id = v.user_id AND account.status = %d
                """.formatted(AccountStatus.ACTIVE.code()), rs -> {
            byUser.computeIfAbsent(rs.getLong("user_id"), ignored -> new ArrayList<>()).add(new Interaction(
                    rs.getLong("article_id"), InteractionKind.VIEW,
                    rs.getObject("last_viewed_at", OffsetDateTime.class).toInstant(), rs.getInt("view_days")));
        });
        return byUser;
    }

    private static List<Long> allPublicArticleIds(NamedParameterJdbcTemplate jdbc) {
        return jdbc.getJdbcTemplate().queryForList("""
                SELECT id FROM content.article
                WHERE status = 'PUBLISHED' AND visibility = 'PUBLIC' AND deleted_at IS NULL
                """, Long.class);
    }

    private static RankingWeights weights(double... components) {
        return new RankingWeights(components[0], components[1], components[2], components[3], components[4],
                components[5], components[6], components[7]);
    }

    private static RankingWeights with(RankingWeights weights, int index, double value) {
        double[] components = components(weights);
        components[index] = value;
        return weights(components);
    }

    private static double[] components(RankingWeights weights) {
        return new double[] {weights.interest(), weights.similar(), weights.title(), weights.following(),
                weights.trending(), weights.fresh(), weights.authorAffinity(), weights.typeAffinity()};
    }

    private static String describe(RankingWeights weights) {
        double[] components = components(weights);
        List<String> parts = new ArrayList<>();
        for (int index = 0; index < components.length; index++) {
            parts.add(String.format("%s %.2f", WEIGHT_NAMES[index], components[index]));
        }
        return String.join("，", parts);
    }

    private static PGSimpleDataSource readOnlyDevelopmentDatabase() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(setting("EUFRAME_DB_URL", "jdbc:postgresql://localhost:5432/euframe_next"));
        dataSource.setUser(setting("EUFRAME_DB_USERNAME", null));
        dataSource.setPassword(setting("EUFRAME_DB_PASSWORD", null));
        dataSource.setReadOnly(true);
        dataSource.setOptions("-c default_transaction_read_only=on");
        return dataSource;
    }

    private static String setting(String name, String fallback) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) value = System.getProperty(name, fallback);
        if (value == null) throw new IllegalStateException("缺少 " + name);
        return value;
    }

    /** @param viewsUsed 训练输入里用了几条浏览 */
    private record Split(UserSignals training, Set<Long> heldOut, int viewsUsed) { }

    private record Prepared(Split split, RecommendationPipeline.Candidates candidates) { }

    private record Metrics(double hitRate, double recall, double ndcg, double coverage, double millisPerUser) { }

    private record Calibration(RankingWeights weights, Metrics metrics, int evaluated) { }
}
