package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.evaluation.application.EvaluationFilter;
import com.eypasoft.euframe.commerce.evaluation.application.ReplyFilter;
import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationImages;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.product.adapter.out.persistence.ProductEntity;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 商品评价在真实 PostgreSQL 上的持久化语义。
 *
 * <p>这里要证的几件事在内存替身里都证不了：商户范围那条跨包 JPQL 子查询真的能跑、
 * 晒图地址的 CHECK 真的在拦、唯一约束允许多条旧站导入的 NULL 订单行、
 * 删商品会级联带走评价与晒图、分页排序与屏蔽过滤写对了。</p>
 */
class ProductEvaluationPersistenceIntegrationTest {

    private static final long AUTHOR_ID = 9951L;
    private static final long OWNER_ID = 9952L;
    private static final long OTHER_OWNER_ID = 9953L;
    private static final long ADMIN_ID = 9954L;
    private static final long OTHER_AUTHOR_ID = 9955L;
    private static final Instant T0 = Instant.parse("2026-09-24T08:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private ProductEvaluationPersistencePort storage;
    private long merchantId;
    private long otherMerchantId;
    private long productId;
    private long otherProductId;
    private int lineSequence;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        // 评价的商户范围查询按实体名引用商品实体，所以两个包都要扫到
        factory.setPackagesToScan(ProductEvaluationEntity.class.getPackageName(),
                ProductEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.getJpaPropertyMap().put("hibernate.generate_statistics", "true");
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        storage = new JpaProductEvaluationStorageAdapter(
                transactional(repositories.getRepository(ProductEvaluationRepository.class), transactions),
                transactional(repositories.getRepository(ProductEvaluationImageRepository.class), transactions),
                Clock.fixed(T0, ZoneOffset.UTC));

        for (long id : new long[]{AUTHOR_ID, OTHER_AUTHOR_ID, OWNER_ID, OTHER_OWNER_ID, ADMIN_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'evaluation_probe_" + id + "', 0, 1)");
        }
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '评价测试商户') RETURNING id");
        otherMerchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OTHER_OWNER_ID + ", '别家商户') RETURNING id");
        productId = insertProduct(merchantId, "亚克力立牌");
        otherProductId = insertProduct(otherMerchantId, "别家的徽章");
    }

    @AfterEach
    void tearDown() {
        // 订单先删（级联带走订单行与挂在行上的评价），再删商品（级联带走其余评价与晒图）
        executeSql("DELETE FROM commerce.shop_order WHERE buyer_user_id IN ("
                + AUTHOR_ID + ", " + OTHER_AUTHOR_ID + ")");
        executeSql("DELETE FROM commerce.product WHERE merchant_id IN (" + merchantId + ", " + otherMerchantId + ")");
        executeSql("DELETE FROM commerce.merchant WHERE id IN (" + merchantId + ", " + otherMerchantId + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN ("
                + AUTHOR_ID + ", " + OTHER_AUTHOR_ID + ", " + OWNER_ID + ", " + OTHER_OWNER_ID + ", " + ADMIN_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void keepsPhotosInUploadOrderAndTheReplyThroughTheRoundTrip() {
        ProductEvaluation saved = storage.save(evaluation(productId, 5, false, T0,
                List.of("https://cdn.example.com/b.jpg", "/api/v1/media/9001/content",
                        "https://cdn.example.com/c.jpg")));
        saved.reply("谢谢喜欢", T0.plusSeconds(60));
        storage.save(saved);

        ProductEvaluation reloaded = storage.findById(saved.id()).orElseThrow();

        assertThat(reloaded.images().urls()).containsExactly("https://cdn.example.com/b.jpg",
                "/api/v1/media/9001/content", "https://cdn.example.com/c.jpg");
        assertThat(reloaded.reply().content()).isEqualTo("谢谢喜欢");
        assertThat(reloaded.reply().repliedAt()).isEqualTo(T0.plusSeconds(60));
        assertThat(reloaded.content()).isEqualTo("评价内容");
    }

    @Test
    void allowsOneEvaluationPerPurchasedLine() {
        long lineId = insertOrderLine(productId);
        storage.save(ProductEvaluation.submit(productId, lineId, AUTHOR_ID, 5, null, EvaluationImages.none(), false, T0));

        // 并发下两次提交都过了 exists 检查时，由唯一约束兜底。断言约束名而不是异常类型：
        // 这个手工夹具没有 Spring 的异常翻译，应用里仓储代理会把它翻成
        // DataIntegrityViolationException，再由全局异常处理变成 409。
        assertThatThrownBy(() -> storage.save(ProductEvaluation.submit(productId, lineId, AUTHOR_ID, 1, null,
                EvaluationImages.none(), false, T0)))
                .hasMessageContaining("uk_product_evaluation_order_line");
    }

    @Test
    void letsManyImportedEvaluationsShareTheAbsenceOfAnOrderLine() {
        executeSql("INSERT INTO commerce.product_evaluation (product_id, order_line_id, author_user_id, score)"
                + " VALUES (" + productId + ", NULL, " + AUTHOR_ID + ", 5), (" + productId + ", NULL, " + AUTHOR_ID + ", 4)");

        List<ProductEvaluation> imported = storage.findVisibleByProduct(productId, EvaluationFilter.ALL,
                new PageWindow(0, 10)).content();

        // PostgreSQL 的唯一约束允许多个 NULL：旧站导入的评价不会互相冲突
        assertThat(imported).hasSize(2).allSatisfy(evaluation -> assertThat(evaluation.isImported()).isTrue());
    }

    @Test
    void servesTheStorefrontNewestFirstAndWithoutHiddenOnes() {
        storage.save(evaluation(productId, 5, false, T0, List.of()));
        storage.save(evaluation(productId, 4, false, T0.plusSeconds(10), List.of("https://cdn.example.com/a.jpg")));
        ProductEvaluation hidden = storage.save(evaluation(productId, 1, false, T0.plusSeconds(20), List.of()));
        hidden.hide(ADMIN_ID, "人身攻击", T0.plusSeconds(30));
        storage.save(hidden);

        List<ProductEvaluation> page = storage.findVisibleByProduct(productId, EvaluationFilter.ALL,
                new PageWindow(0, 10)).content();

        assertThat(page).extracting(ProductEvaluation::score).containsExactly(4, 5);
        assertThat(storage.findVisibleByProduct(productId, EvaluationFilter.WITH_IMAGES, new PageWindow(0, 10))
                .content()).extracting(ProductEvaluation::score).containsExactly(4);
        assertThat(storage.findVisibleByProduct(productId, EvaluationFilter.NEGATIVE, new PageWindow(0, 10))
                .content()).isEmpty();
    }

    @Test
    void summarizesOnlyWhatTheStorefrontShows() {
        storage.save(evaluation(productId, 5, false, T0, List.of(
                "https://cdn.example.com/a.jpg", "https://cdn.example.com/b.jpg", "https://cdn.example.com/c.jpg")));
        storage.save(evaluation(productId, 5, false, T0, List.of()));
        insertSystemDefault(productId, T0.plusSeconds(10));
        storage.save(evaluation(productId, 3, false, T0, List.of("https://cdn.example.com/d.jpg")));
        ProductEvaluation hidden = storage.save(evaluation(productId, 1, false, T0, List.of(
                "https://cdn.example.com/hidden-1.jpg", "https://cdn.example.com/hidden-2.jpg")));
        hidden.hide(ADMIN_ID, "广告引流", T0);
        storage.save(hidden);
        storage.save(evaluation(otherProductId, 4, false, T0, List.of("https://cdn.example.com/other.jpg")));

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        EvaluationSummary summary = storage.summarizeVisible(productId);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(summary.total()).isEqualTo(4);
        assertThat(summary.countByScore())
                .containsEntry(5, 3L)
                .containsEntry(4, 0L)
                .containsEntry(3, 1L)
                .containsEntry(2, 0L)
                .containsEntry(1, 0L);
        assertThat(summary.systemDefaults()).isEqualTo(1);
        assertThat(summary.withImages()).isEqualTo(2);
        assertThat(summary.averageScore()).isEqualByComparingTo("4.5");
    }

    @Test
    void summarizesProductWithNoVisibleReviewsInSingleQuery() {
        ProductEvaluation hiddenOnly = storage.save(evaluation(productId, 2, false, T0,
                List.of("https://cdn.example.com/hidden.jpg")));
        hiddenOnly.hide(ADMIN_ID, "刷屏", T0);
        storage.save(hiddenOnly);

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        EvaluationSummary summary = storage.summarizeVisible(productId);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(summary).isEqualTo(EvaluationSummary.empty());
        assertThat(summary.countByScore())
                .containsEntry(5, 0L)
                .containsEntry(4, 0L)
                .containsEntry(3, 0L)
                .containsEntry(2, 0L)
                .containsEntry(1, 0L);
        assertThat(summary.systemDefaults()).isZero();
        assertThat(summary.withImages()).isZero();
        assertThat(summary.averageScore()).isNull();
    }

    @Test
    void scopesTheMerchantViewToItsOwnProductsAndSplitsByReply() {
        ProductEvaluation replied = storage.save(evaluation(productId, 5, false, T0, List.of()));
        replied.reply("谢谢", T0);
        storage.save(replied);
        storage.save(evaluation(productId, 2, false, T0.plusSeconds(5), List.of()));
        storage.save(evaluation(otherProductId, 1, false, T0, List.of()));

        PageWindow window = new PageWindow(0, 10);
        assertThat(storage.findVisibleByMerchant(merchantId, ReplyFilter.ALL, window).content())
                .extracting(ProductEvaluation::productId).containsOnly(productId).hasSize(2);
        assertThat(storage.findVisibleByMerchant(merchantId, ReplyFilter.REPLIED, window).content())
                .extracting(ProductEvaluation::score).containsExactly(5);
        assertThat(storage.findVisibleByMerchant(merchantId, ReplyFilter.UNREPLIED, window).content())
                .extracting(ProductEvaluation::score).containsExactly(2);
    }

    @Test
    void letsThePlatformSeeHiddenEvaluationsSeparately() {
        storage.save(evaluation(productId, 5, false, T0, List.of()));
        ProductEvaluation hidden = storage.save(evaluation(productId, 1, true, T0, List.of()));
        hidden.hide(ADMIN_ID, "广告引流", T0);
        storage.save(hidden);

        PageWindow window = new PageWindow(0, 10);
        assertThat(storage.findForModeration(EvaluationVisibility.ALL, window).totalElements()).isEqualTo(2);
        assertThat(storage.findForModeration(EvaluationVisibility.HIDDEN, window).content())
                .singleElement().satisfies(evaluation -> {
                    assertThat(evaluation.hiding().reason()).isEqualTo("广告引流");
                    assertThat(evaluation.hiding().hiddenBy()).isEqualTo(ADMIN_ID);
                });
        assertThat(storage.findForModeration(EvaluationVisibility.VISIBLE, window).totalElements()).isEqualTo(1);
    }

    @Test
    void filtersModerationQueueByFocusKeywordProductAndAuthor() {
        ProductEvaluation lowScoreWithReply = storage.save(ProductEvaluation.submit(
                productId, insertOrderLine(productId, AUTHOR_ID), AUTHOR_ID,
                1, "买了100件发现掉漆", EvaluationImages.none(), true, T0
        ));
        lowScoreWithReply.reply("已安排顺丰补发", T0.plusSeconds(10));
        storage.save(lowScoreWithReply);

        ProductEvaluation withPhotosAndPercent = storage.save(ProductEvaluation.submit(
                productId, insertOrderLine(productId, OTHER_AUTHOR_ID), OTHER_AUTHOR_ID,
                5, "还原度100%超赞", new EvaluationImages(List.of("https://cdn.example.com/p1.jpg")),
                false, T0.plusSeconds(20)
        ));

        ProductEvaluation otherProductHidden = storage.save(ProductEvaluation.submit(
                otherProductId, insertOrderLine(otherProductId, OTHER_AUTHOR_ID), OTHER_AUTHOR_ID,
                2, "广告引流词", EvaluationImages.none(), false, T0.plusSeconds(30)
        ));
        otherProductHidden.hide(ADMIN_ID, "广告引流", T0.plusSeconds(40));
        storage.save(otherProductHidden);

        PageWindow window = new PageWindow(0, 10);

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.VISIBLE, ModerateEvaluationUseCase.ModerationFocus.NEGATIVE, null, null, null
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(lowScoreWithReply.id());

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.WITH_IMAGES, null, null, null
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(withPhotosAndPercent.id());

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, "顺丰补发", null, null
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(lowScoreWithReply.id());

        // 验证 LIKE 通配符转义：搜 "100%" 只命中含字面量百分号的评价，不把 "100件" 当通配符命中
        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, "100%", null, null
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(withPhotosAndPercent.id());

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL,
                null, productId, OTHER_AUTHOR_ID
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(withPhotosAndPercent.id());
    }

    @Test
    void matchesModerationKeywordAcrossContentReplyContentAndNullFields() {
        ProductEvaluation contentOnly = storage.save(ProductEvaluation.submit(
                productId, insertOrderLine(productId, AUTHOR_ID), AUTHOR_ID,
                5, "BlueSky Acrylic Stand", EvaluationImages.none(), false, T0
        ));

        ProductEvaluation replyOnly = storage.save(ProductEvaluation.submit(
                productId, insertOrderLine(productId, OTHER_AUTHOR_ID), OTHER_AUTHOR_ID,
                4, null, EvaluationImages.none(), false, T0.plusSeconds(10)
        ));
        replyOnly.reply("ExpressCourier Dispatched", T0.plusSeconds(20));
        storage.save(replyOnly);

        // 评价正文和回复均为空（例如系统默认好评），不应命中任何关键字查询
        insertSystemDefault(productId, T0.plusSeconds(30));

        PageWindow window = new PageWindow(0, 10);

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, "BLUESKY", null, null
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(contentOnly.id());

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, "expresscourier", null, null
        ), window).content())
                .extracting(ProductEvaluation::id)
                .containsExactly(replyOnly.id());

        assertThat(storage.findForModeration(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, "nonexistent_token", null, null
        ), window).content())
                .isEmpty();
    }

    @Test
    void usesBothTrigramIndexesViaBitmapOrForModerationKeywordSearch() {
        String contentIndexDef = queryString("SELECT indexdef FROM pg_indexes"
                + " WHERE schemaname = 'commerce' AND tablename = 'product_evaluation'"
                + " AND indexname = 'idx_product_evaluation_content_trgm'");
        String replyIndexDef = queryString("SELECT indexdef FROM pg_indexes"
                + " WHERE schemaname = 'commerce' AND tablename = 'product_evaluation'"
                + " AND indexname = 'idx_product_evaluation_reply_content_trgm'");

        assertThat(contentIndexDef)
                .contains("USING gin")
                .contains("lower((content)::text)")
                .contains("gin_trgm_ops")
                .contains("WHERE (content IS NOT NULL)");
        assertThat(replyIndexDef)
                .contains("USING gin")
                .contains("lower((reply_content)::text)")
                .contains("gin_trgm_ops")
                .contains("WHERE (reply_content IS NOT NULL)");

        // 写入足够多的无关评价与 2 条命中评价（分别命中 content 与 reply_content），清理 GIN pending list 并更新统计信息后验证计划
        executeSql("INSERT INTO commerce.product_evaluation"
                + " (product_id, order_line_id, author_user_id, score, content, reply_content, replied_at, created_at, updated_at)"
                + " SELECT " + productId + ", NULL, " + AUTHOR_ID + ", 5,"
                + " 'regular buyer review number ' || gs,"
                + " CASE WHEN gs % 2 = 0 THEN 'regular merchant reply number ' || gs ELSE NULL END,"
                + " CASE WHEN gs % 2 = 0 THEN now() - (gs || ' seconds')::interval ELSE NULL END,"
                + " now() - (gs || ' seconds')::interval, now() - (gs || ' seconds')::interval"
                + " FROM generate_series(1, 2000) gs");
        executeSql("INSERT INTO commerce.product_evaluation"
                + " (product_id, order_line_id, author_user_id, score, content, reply_content, replied_at, created_at, updated_at)"
                + " VALUES (" + productId + ", NULL, " + AUTHOR_ID + ", 4,"
                + " 'package arrived with Xyzw intact', NULL, NULL, now(), now()),"
                + " (" + productId + ", NULL, " + OTHER_AUTHOR_ID + ", 3,"
                + " NULL, 'merchant resent via Xyzw courier', now(), now(), now())");
        queryLong("SELECT gin_clean_pending_list('commerce.idx_product_evaluation_content_trgm')");
        queryLong("SELECT gin_clean_pending_list('commerce.idx_product_evaluation_reply_content_trgm')");
        executeSql("ANALYZE commerce.product_evaluation");

        String whereClause = "WHERE (content IS NOT NULL AND lower(content) LIKE '%xyzw%' ESCAPE '\\')"
                + " OR (reply_content IS NOT NULL AND lower(reply_content) LIKE '%xyzw%' ESCAPE '\\')";

        String pagePlan = explainAnalyze("SELECT id FROM commerce.product_evaluation "
                + whereClause + " ORDER BY created_at DESC, id DESC LIMIT 20");
        String countPlan = explainAnalyze("SELECT count(*) FROM commerce.product_evaluation " + whereClause);

        assertThat(countPlan)
                .as("Count query EXPLAIN (ANALYZE, BUFFERS):\n%s\n\nPage query EXPLAIN (ANALYZE, BUFFERS):\n%s",
                        countPlan, pagePlan)
                .contains("BitmapOr")
                .contains("idx_product_evaluation_content_trgm")
                .contains("idx_product_evaluation_reply_content_trgm");
        assertThat(pagePlan)
                .as("Page query EXPLAIN (ANALYZE, BUFFERS):\n%s\n\nCount query EXPLAIN (ANALYZE, BUFFERS):\n%s",
                        pagePlan, countPlan)
                .contains("BitmapOr")
                .contains("idx_product_evaluation_content_trgm")
                .contains("idx_product_evaluation_reply_content_trgm");
    }

    @Test
    void putsWhatBuyersWroteAheadOfSystemDefaultsAndCountsTheDefaults() {
        // 默认好评只来自导入，直接按导入的写法落库；它比买家写的评价更新
        storage.save(evaluation(productId, 2, false, T0, List.of()));
        insertSystemDefault(productId, T0.plusSeconds(60));

        List<ProductEvaluation> page = storage.findVisibleByProduct(productId, EvaluationFilter.ALL,
                new PageWindow(0, 10)).content();
        assertThat(page).extracting(ProductEvaluation::systemDefault).containsExactly(false, true);
        assertThat(page.get(1).content()).isNull();

        EvaluationSummary summary = storage.summarizeVisible(productId);
        assertThat(summary.total()).isEqualTo(2);
        assertThat(summary.systemDefaults()).isEqualTo(1);
        // 默认好评不回复：不进「待回复」，但「全部」里有它
        PageWindow window = new PageWindow(0, 10);
        assertThat(storage.findVisibleByMerchant(merchantId, ReplyFilter.UNREPLIED, window).content())
                .extracting(ProductEvaluation::score).containsExactly(2);
        assertThat(storage.findVisibleByMerchant(merchantId, ReplyFilter.ALL, window).totalElements()).isEqualTo(2);
    }

    @Test
    void theDatabaseRefusesASystemDefaultThatCarriesBuyerContent() {
        for (String row : List.of("5, '系统默认好评', false", "4, NULL, false", "5, NULL, true")) {
            assertThatThrownBy(() -> executeSql("INSERT INTO commerce.product_evaluation"
                    + " (product_id, author_user_id, score, content, is_anonymous, is_system_default)"
                    + " VALUES (" + productId + ", " + AUTHOR_ID + ", " + row + ", true)"))
                    .as(row)
                    .hasMessageContaining("ck_product_evaluation_system_default");
        }
    }

    @Test
    void theDatabaseRejectsUnsafePhotoAddressesEvenWhenTheApplicationIsBypassed() {
        long evaluationId = storage.save(evaluation(productId, 5, false, T0, List.of())).id();

        // 导入脚本之类绕过应用层的写入，最后一道关是 CHECK
        for (String unsafe : List.of("javascript:alert(1)", "http://cdn.example.com/a.jpg",
                "/api/uploads/../../etc/passwd", "https://user:pass@evil.com/a.jpg")) {
            assertThatThrownBy(() -> executeSql("INSERT INTO commerce.product_evaluation_image"
                    + " (evaluation_id, sort_order, image_url) VALUES (" + evaluationId + ", 0, '" + unsafe + "')"))
                    .as(unsafe)
                    .hasMessageContaining("ck_product_evaluation_image_url");
        }
    }

    @Test
    void deletingTheProductTakesItsEvaluationsAndPhotosWithIt() {
        long evaluationId = storage.save(evaluation(productId, 5, false, T0,
                List.of("https://cdn.example.com/a.jpg"))).id();

        executeSql("DELETE FROM commerce.product WHERE id = " + productId);

        assertThat(queryLong("SELECT count(*) FROM commerce.product_evaluation WHERE id = " + evaluationId)).isZero();
        assertThat(queryLong("SELECT count(*) FROM commerce.product_evaluation_image WHERE evaluation_id = "
                + evaluationId)).isZero();
    }

    private ProductEvaluation evaluation(long product, int score, boolean anonymous, Instant at, List<String> images) {
        return ProductEvaluation.submit(product, insertOrderLine(product), AUTHOR_ID, score, "评价内容",
                new EvaluationImages(images), anonymous, at);
    }

    /** 按旧站导入的写法落一条系统默认好评：无订单行、无文字、5 星。 */
    private void insertSystemDefault(long product, Instant at) {
        executeSql("INSERT INTO commerce.product_evaluation (product_id, order_line_id, author_user_id, score,"
                + " is_system_default, created_at, updated_at) VALUES (" + product + ", NULL, " + AUTHOR_ID
                + ", 5, true, '" + at + "', '" + at + "')");
    }

    private long insertProduct(long merchant, String title) {
        return queryLong("INSERT INTO commerce.product (merchant_id, title, status, listed_at)"
                + " VALUES (" + merchant + ", '" + title + "', 'LISTED', now()) RETURNING id");
    }

    /** 每条评价要挂在一条独立的已完成订单行上（order_line_id 唯一）。 */
    private long insertOrderLine(long product) {
        return insertOrderLine(product, AUTHOR_ID);
    }

    private long insertOrderLine(long product, long buyerUserId) {
        long merchant = queryLong("SELECT merchant_id FROM commerce.product WHERE id = " + product);
        long orderId = queryLong("INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, status,"
                + " paid_at, payment_method)"
                + " VALUES ('EVAL-IT-" + (++lineSequence) + "-" + System.nanoTime() + "', " + buyerUserId + ", "
                + merchant + ", 'FULFILLED', now(), 'CASH') RETURNING id");
        return queryLong("INSERT INTO commerce.order_line (order_id, product_id, product_title, sku_name,"
                + " unit_price_amount, quantity, line_total_amount)"
                + " VALUES (" + orderId + ", " + product + ", '立牌', '云宝黛西款', 39.00, 1, 39.00) RETURNING id");
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private static long queryLong(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static String queryString(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            try (ResultSet rs = statement.getResultSet()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static String explainAnalyze(String sql) {
        StringBuilder plan = new StringBuilder();
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET LOCAL enable_seqscan = off");
                try (ResultSet rs = statement.executeQuery("EXPLAIN (ANALYZE, BUFFERS) " + sql)) {
                    while (rs.next()) {
                        if (!plan.isEmpty()) {
                            plan.append('\n');
                        }
                        plan.append(rs.getString(1));
                    }
                }
                connection.rollback();
                return plan.toString();
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
