package com.eypasoft.euframe.content.adapter.out.search;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchIndexLoader;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchReader;
import com.eypasoft.euframe.content.adapter.out.persistence.SearchIndexArticleProjection;
import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader.SearchRow;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchPublishedWithin;
import com.eypasoft.euframe.content.api.query.ContentSearchSort;
import com.eypasoft.euframe.meilisearch.MeilisearchClient;
import com.eypasoft.euframe.meilisearch.MeilisearchConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class MeilisearchContentSearchAdapterTest {
    private HttpServer server;
    private String baseUrl;
    private MeilisearchClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (client != null) client.close();
        if (server != null) server.stop(0);
    }

    @Test
    void bootstrapsMeilisearchPreventsCountOracleLeakAndFallsBackTransparentlyOnOutage() {
        AtomicBoolean failNextSearch = new AtomicBoolean(false);
        server.createContext("/health", exchange -> respond(exchange, 200, "{\"status\":\"available\"}"));
        server.createContext("/indexes", exchange -> respond(exchange, 202, "{\"taskUid\":1}"));
        server.createContext("/indexes/euframe_articles", exchange -> respond(exchange, 404, "{\"code\":\"index_not_found\"}"));
        server.createContext("/indexes/euframe_articles/settings", exchange -> respond(exchange, 202, "{\"taskUid\":2}"));
        server.createContext("/indexes/euframe_articles/settings/synonyms", exchange -> respond(exchange, 202, "{\"taskUid\":3}"));
        server.createContext("/indexes/euframe_articles/stats", exchange -> respond(exchange, 200, "{\"numberOfDocuments\":0}"));
        server.createContext("/indexes/euframe_articles/documents", exchange -> respond(exchange, 202, "{\"taskUid\":4}"));
        server.createContext("/tasks/", exchange -> respond(exchange, 200, "{\"status\":\"succeeded\"}"));
        server.createContext("/indexes/euframe_articles/search", exchange -> {
            if (failNextSearch.get()) {
                respond(exchange, 503, "{\"message\":\"maintenance\"}");
                return;
            }
            respond(exchange, 200, "{\"hits\":[{\"articleId\":202},{\"articleId\":101}],\"totalHits\":2}");
        });
        server.start();

        JdbcContentSearchReader fallback = mock(JdbcContentSearchReader.class);
        JdbcContentSearchIndexLoader loader = mock(JdbcContentSearchIndexLoader.class);
        when(loader.loadSynonymSnapshot()).thenReturn(
                new SynonymSnapshot(1L, 1, Map.of("紫悦", List.of("暮光闪闪"))));
        SearchIndexArticleProjection doc = new SearchIndexArticleProjection(
                "a_202", 202L, "天琴的人类学", List.of("天琴"), List.of(), "简介", "正文",
                "VIDEO", "GENERAL", List.of(1L), 50L, 1700000000000L);
        when(loader.loadPublicBatchAfterId(eq(0L), anyInt()))
                .thenReturn(new JdbcContentSearchIndexLoader.FullScanBatch(List.of(doc), 202L));
        when(loader.loadPublicBatchAfterId(eq(202L), anyInt()))
                .thenReturn(new JdbcContentSearchIndexLoader.FullScanBatch(List.of(), 202L));
        when(loader.claimDirtyBatch(anyInt())).thenReturn(List.of());

        SearchRow row202 = sampleRow(202L, "天琴的人类学");
        SearchRow row101 = sampleRow(101L, "天琴同人番外");
        when(fallback.hydrateByIds(List.of(202L, 101L), ContentRating.GENERAL)).thenReturn(List.of(row202, row101));
        when(fallback.hydrateByIds(List.of(202L, 101L), ContentRating.ADULT)).thenReturn(List.of());
        when(fallback.search(eq("天琴"), eq(ArticleType.VIDEO), any(), eq(false), eq(ContentRating.GENERAL)))
                .thenReturn(PageResult.of(List.of(row101), new PageWindow(0, 20), 1L));

        client = new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl, "master-key", "euframe_",
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(10)));
        MeilisearchContentSearchAdapter adapter = new MeilisearchContentSearchAdapter(
                fallback, loader, ContentPolicyTestFixture.allowingReads(), Optional.of(client));

        var status = adapter.synchronize(false);
        assertThat(status.indexReady()).isTrue();
        assertThat(status.activeSynonymGroups()).isEqualTo(1);

        // Meilisearch 正常在线：按外部引擎相关性顺序（202 在前，101 在后）经数据库回填
        PageResult<SearchRow> onlinePage = adapter.search("天琴", ArticleType.VIDEO, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(onlinePage.content()).extracting(SearchRow::id).containsExactly(202L, 101L);
        assertThat(onlinePage.totalElements()).isEqualTo(2L);

        // 当召回结果全部被数据库权限终审拦截为空时，totalElements 必须为 0（杜绝非公开文档存在性侧信道泄露）
        PageResult<SearchRow> emptyFiltered = adapter.search("天琴", ArticleType.VIDEO, new PageWindow(0, 20), false, ContentRating.ADULT);
        assertThat(emptyFiltered.content()).isEmpty();
        assertThat(emptyFiltered.totalElements()).isZero();

        // Meilisearch 突发 503：自动熔断并零中断退回 PostgreSQL 检索
        failNextSearch.set(true);
        PageResult<SearchRow> fallbackPage = adapter.search("天琴", ArticleType.VIDEO, new PageWindow(0, 20), false, ContentRating.GENERAL);
        assertThat(fallbackPage.content()).extracting(SearchRow::id).containsExactly(101L);
        verify(fallback).search(eq("天琴"), eq(ArticleType.VIDEO), any(), eq(false), eq(ContentRating.GENERAL));
    }

    @Test
    void configuresPublishedAtFilterableAndGeneratesMultiTagExcludeTimeAndSortPayloads() {
        AtomicReference<String> capturedSettingsBody = new AtomicReference<>();
        List<String> capturedSearchBodies = new ArrayList<>();
        AtomicBoolean failNextSearch = new AtomicBoolean(false);
        server.createContext("/health", exchange -> respond(exchange, 200, "{\"status\":\"available\"}"));
        server.createContext("/indexes", exchange -> respond(exchange, 202, "{\"taskUid\":1}"));
        server.createContext("/indexes/euframe_articles", exchange -> respond(exchange, 404, "{\"code\":\"index_not_found\"}"));
        server.createContext("/indexes/euframe_articles/settings", exchange -> {
            capturedSettingsBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 202, "{\"taskUid\":2}");
        });
        server.createContext("/indexes/euframe_articles/settings/synonyms", exchange -> respond(exchange, 202, "{\"taskUid\":3}"));
        server.createContext("/indexes/euframe_articles/stats", exchange -> respond(exchange, 200, "{\"numberOfDocuments\":1}"));
        server.createContext("/indexes/euframe_articles/documents", exchange -> respond(exchange, 202, "{\"taskUid\":4}"));
        server.createContext("/tasks/", exchange -> respond(exchange, 200, "{\"status\":\"succeeded\"}"));
        server.createContext("/indexes/euframe_articles/search", exchange -> {
            capturedSearchBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (failNextSearch.get()) {
                respond(exchange, 503, "{\"message\":\"maintenance\"}");
                return;
            }
            respond(exchange, 200, "{\"hits\":[{\"articleId\":202}],\"totalHits\":1}");
        });
        server.start();

        JdbcContentSearchReader fallback = mock(JdbcContentSearchReader.class);
        JdbcContentSearchIndexLoader loader = mock(JdbcContentSearchIndexLoader.class);
        when(loader.loadSynonymSnapshot()).thenReturn(new SynonymSnapshot(1L, 0, Map.of()));
        when(loader.loadPublicBatchAfterId(eq(0L), anyInt()))
                .thenReturn(new JdbcContentSearchIndexLoader.FullScanBatch(List.of(), 0L));
        when(loader.claimDirtyBatch(anyInt())).thenReturn(List.of());

        SearchRow row202 = sampleRow(202L, "天琴的人类学");
        when(fallback.hydrateByIds(List.of(202L), ContentRating.GENERAL)).thenReturn(List.of(row202));
        when(fallback.resolveTagFilter(any(), any())).thenCallRealMethod();
        when(fallback.resolveCanonicalTagIds(Set.of("alias_a", "tag_b", "alias_exc", "unknown_exc")))
                .thenReturn(Map.of("alias_a", 10L, "tag_b", 20L, "alias_exc", 30L));
        when(fallback.resolveCanonicalTagIds(Set.of("unknown_inc"))).thenReturn(Map.of());
        when(fallback.resolveCanonicalTagIds(Set.of("alias_a", "canonical_a")))
                .thenReturn(Map.of("alias_a", 10L, "canonical_a", 10L));

        client = new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl, "master-key", "euframe_",
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(10)));
        MeilisearchContentSearchAdapter adapter = new MeilisearchContentSearchAdapter(
                fallback, loader, ContentPolicyTestFixture.allowingReads(), Optional.of(client));
        adapter.synchronize(false);

        assertThat(capturedSettingsBody.get()).contains("\"publishedAtEpochMs\"");
        assertThat(capturedSettingsBody.get()).contains("\"filterableAttributes\"");

        // 1. POPULAR + multi-tag AND + NOT exclude + publishedWithin=WEEK (unknown excluded tag ignored)
        ContentSearchCriteria popularCriteria = new ContentSearchCriteria(
                "天琴", ArticleType.VIDEO, ContentSearchSort.POPULAR, ContentSearchPublishedWithin.WEEK,
                List.of("alias_a", "tag_b"), List.of("alias_exc", "unknown_exc"));
        PageResult<SearchRow> popularPage = adapter.search(popularCriteria, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(popularPage.content()).extracting(SearchRow::id).containsExactly(202L);
        String popularPayload = capturedSearchBodies.getLast();
        assertThat(popularPayload).contains("tagIds = 10 AND tagIds = 20 AND NOT tagIds = 30 AND publishedAtEpochMs >= ");
        assertThat(popularPayload).contains("\"sort\":[\"likeCount:desc\",\"publishedAtEpochMs:desc\"]");

        // 2. NEWEST sort -> publishedAtEpochMs:desc
        ContentSearchCriteria newestCriteria = new ContentSearchCriteria(
                "天琴", null, ContentSearchSort.NEWEST, ContentSearchPublishedWithin.ALL,
                List.of(), List.of());
        adapter.search(newestCriteria, new PageWindow(0, 20), ContentRating.GENERAL);
        String newestPayload = capturedSearchBodies.getLast();
        assertThat(newestPayload).contains("\"sort\":[\"publishedAtEpochMs:desc\"]");
        assertThat(newestPayload).doesNotContain("publishedAtEpochMs >=");

        // 3. Unknown included tag short-circuits to empty without calling Meilisearch
        int callsBefore = capturedSearchBodies.size();
        ContentSearchCriteria unknownInclude = new ContentSearchCriteria(
                "", null, ContentSearchSort.NEWEST, ContentSearchPublishedWithin.ALL,
                List.of("unknown_inc"), List.of());
        assertThat(adapter.search(unknownInclude, new PageWindow(0, 20), ContentRating.GENERAL).content()).isEmpty();
        assertThat(capturedSearchBodies).hasSize(callsBefore);

        // 4. Contradictory canonical include + exclude short-circuits to empty without calling Meilisearch
        ContentSearchCriteria contradictory = new ContentSearchCriteria(
                "", null, ContentSearchSort.NEWEST, ContentSearchPublishedWithin.ALL,
                List.of("alias_a"), List.of("canonical_a"));
        assertThat(adapter.search(contradictory, new PageWindow(0, 20), ContentRating.GENERAL).content()).isEmpty();
        assertThat(capturedSearchBodies).hasSize(callsBefore);

        // 5. Outage falls back to JdbcContentSearchReader.search(criteria, ...)
        failNextSearch.set(true);
        when(fallback.search(eq(popularCriteria), any(), eq(ContentRating.GENERAL)))
                .thenReturn(PageResult.of(List.of(row202), new PageWindow(0, 20), 1L));
        PageResult<SearchRow> fallbackPage = adapter.search(popularCriteria, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(fallbackPage.content()).extracting(SearchRow::id).containsExactly(202L);
        verify(fallback).search(eq(popularCriteria), any(), eq(ContentRating.GENERAL));
    }

    @Test
    void suggestionsHydratesOnlyVisibleTitlesInMeilisearchRankOrderWithSingleLightweightQuery() {
        server.createContext("/health", exchange -> respond(exchange, 200, "{\"status\":\"available\"}"));
        server.createContext("/indexes", exchange -> respond(exchange, 202, "{\"taskUid\":1}"));
        server.createContext("/indexes/euframe_articles", exchange -> respond(exchange, 404, "{\"code\":\"index_not_found\"}"));
        server.createContext("/indexes/euframe_articles/settings", exchange -> respond(exchange, 202, "{\"taskUid\":2}"));
        server.createContext("/indexes/euframe_articles/settings/synonyms", exchange -> respond(exchange, 202, "{\"taskUid\":3}"));
        server.createContext("/indexes/euframe_articles/stats", exchange -> respond(exchange, 200, "{\"numberOfDocuments\":5}"));
        server.createContext("/indexes/euframe_articles/documents", exchange -> respond(exchange, 202, "{\"taskUid\":4}"));
        server.createContext("/tasks/", exchange -> respond(exchange, 200, "{\"status\":\"succeeded\"}"));
        server.createContext("/indexes/euframe_articles/search", exchange -> respond(
                exchange,
                200,
                "{\"hits\":[{\"articleId\":303},{\"articleId\":202},{\"articleId\":404},{\"articleId\":101},{\"articleId\":505}],\"totalHits\":5}"
        ));
        server.start();

        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        doAnswer(invocation -> {
            RowCallbackHandler handler = invocation.getArgument(2);
            // Return DB rows intentionally out of Meilisearch rank order; 404 is invisible so omitted
            List<Map.Entry<Long, String>> visibleRows = List.of(
                    Map.entry(101L, "天琴的人类学"),
                    Map.entry(505L, "天琴同人番外"),
                    Map.entry(202L, "天琴的秘密夜巡"),
                    Map.entry(303L, "天琴的秘密夜巡")
            );
            for (Map.Entry<Long, String> entry : visibleRows) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getLong("id")).thenReturn(entry.getKey());
                when(rs.getString("title")).thenReturn(entry.getValue());
                handler.processRow(rs);
            }
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        JdbcContentSearchReader realFallback = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        JdbcContentSearchIndexLoader loader = mock(JdbcContentSearchIndexLoader.class);
        when(loader.loadSynonymSnapshot()).thenReturn(new SynonymSnapshot(1L, 0, Map.of()));
        when(loader.loadPublicBatchAfterId(eq(0L), anyInt()))
                .thenReturn(new JdbcContentSearchIndexLoader.FullScanBatch(List.of(), 0L));
        when(loader.claimDirtyBatch(anyInt())).thenReturn(List.of());

        client = new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl, "master-key", "euframe_",
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(10)));
        MeilisearchContentSearchAdapter adapter = new MeilisearchContentSearchAdapter(
                realFallback, loader, ContentPolicyTestFixture.allowingReads(), Optional.of(client));
        adapter.synchronize(false);

        List<String> titles = adapter.suggestions("天琴", 2, ContentRating.GENERAL);

        // Rank order preserved (303 -> 202 deduplicated -> 404 invisible -> 101), capped at size=2 (505 excluded)
        assertThat(titles).containsExactly("天琴的秘密夜巡", "天琴的人类学");

        // Exactly one lightweight query on content.article with zero joins, zero LATERAL, and no JdbcGamePreviewBatchLoader calls
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));
        verifyNoMoreInteractions(jdbc);
        String sql = sqlCaptor.getValue();
        assertThat(sql).startsWith("SELECT a.id, a.title FROM content.article a WHERE a.id IN (:articleIds) AND ");
        assertThat(sql).doesNotContainIgnoringCase("JOIN");
        assertThat(sql).doesNotContainIgnoringCase("LATERAL");
        assertThat(sql).doesNotContainIgnoringCase("game_platform");
        assertThat(sql).doesNotContainIgnoringCase("game_screenshot");

        // Invisible ID 404 triggers background self-healing cleanup
        verify(loader, timeout(2000)).enqueueSelfHealingCleanup(List.of(404L));
    }

    private static SearchRow sampleRow(long id, String title) {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        return new SearchRow(id, 1L, title, "简介", null, ArticleType.VIDEO, ArticleStatus.PUBLISHED,
                ContentRating.GENERAL, List.of("天琴"), 100L, 20L, now, now,
                new ContentFeedReader.VideoData(60_000L), 2L, 5L, now);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
