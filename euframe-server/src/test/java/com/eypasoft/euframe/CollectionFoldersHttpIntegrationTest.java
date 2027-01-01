package com.eypasoft.euframe;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class CollectionFoldersHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final ObjectMapper json = JsonMapper.builder().build();

    @Test
    void customCollectionFoldersCrudVisibilityFilteringAndFavoriteCountDeduplication(@Autowired JdbcTemplate jdbc) throws Exception {
        var guest = HttpClient.newHttpClient();
        assertThat(request(guest, "GET", "/api/v1/collections", null).statusCode()).isEqualTo(401);
        assertThat(request(guest, "POST", "/api/v1/collections", "{\"name\":\"Guest\"}").statusCode()).isEqualTo(401);

        var owner = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var reg = request(owner, "POST", "/api/v1/auth/register",
                "{\"username\":\"folderowner\",\"email\":\"folderowner@example.test\",\"password\":\"Password1234\"}");
        assertThat(reg.statusCode()).as(reg.body()).isEqualTo(201);
        long ownerId = json.readTree(reg.body()).path("data").path("id").asLong();
        assertThat(request(owner, "POST", "/api/v1/auth/login",
                "{\"account\":\"folderowner\",\"password\":\"Password1234\"}").statusCode()).isEqualTo(200);

        long article1 = createPublishedArticle(jdbc, ownerId, "Folder Work One");
        long article2 = createPublishedArticle(jdbc, ownerId, "Folder Work Two");

        // GET /api/v1/collections ensures default folder and returns full metadata
        var initialList = request(owner, "GET", "/api/v1/collections", null);
        assertThat(initialList.statusCode()).as(initialList.body()).isEqualTo(200);
        JsonNode initialFolders = json.readTree(initialList.body()).path("data");
        assertThat(initialFolders.size()).isEqualTo(1);
        long defaultFolderId = initialFolders.get(0).path("id").asLong();
        assertThat(initialFolders.get(0).path("isDefault").asBoolean()).isTrue();
        assertThat(initialFolders.get(0).path("visibility").asText()).isEqualTo("PRIVATE");
        assertThat(initialFolders.get(0).path("itemCount").asLong()).isZero();
        assertThat(initialFolders.get(0).path("createdAt").asText()).isNotBlank();
        assertThat(initialFolders.get(0).path("updatedAt").asText()).isNotBlank();

        // POST /api/v1/collections creates public and private custom folders
        var publicRes = request(owner, "POST", "/api/v1/collections",
                "{\"name\":\"Curated Music\",\"description\":\"Favorite tracks\",\"visibility\":\"PUBLIC\"}");
        assertThat(publicRes.statusCode()).as(publicRes.body()).isEqualTo(201);
        long publicFolderId = json.readTree(publicRes.body()).path("data").path("id").asLong();
        assertThat(json.readTree(publicRes.body()).path("data").path("isDefault").asBoolean()).isFalse();

        var privateRes = request(owner, "POST", "/api/v1/collections",
                "{\"name\":\"Reference Art\",\"description\":\"Private refs\",\"visibility\":\"PRIVATE\"}");
        assertThat(privateRes.statusCode()).as(privateRes.body()).isEqualTo(201);
        long privateFolderId = json.readTree(privateRes.body()).path("data").path("id").asLong();

        // Duplicate name (case-insensitive) is rejected with 409
        var dupRes = request(owner, "POST", "/api/v1/collections",
                "{\"name\":\"curated music\",\"visibility\":\"PRIVATE\"}");
        assertThat(dupRes.statusCode()).as(dupRes.body()).isEqualTo(409);

        // Blank name is rejected with 400
        assertThat(request(owner, "POST", "/api/v1/collections", "{\"name\":\"   \"}").statusCode()).isEqualTo(400);

        // GET /api/v1/users/{userId}/collections: guest sees only PUBLIC, owner sees ALL
        var guestFolders = request(guest, "GET", "/api/v1/users/" + ownerId + "/collections", null);
        assertThat(guestFolders.statusCode()).as(guestFolders.body()).isEqualTo(200);
        assertThat(json.readTree(guestFolders.body()).path("data")).hasSize(1);
        assertThat(json.readTree(guestFolders.body()).path("data").get(0).path("id").asLong()).isEqualTo(publicFolderId);

        var ownerProfileFolders = request(owner, "GET", "/api/v1/users/" + ownerId + "/collections", null);
        assertThat(ownerProfileFolders.statusCode()).as(ownerProfileFolders.body()).isEqualTo(200);
        assertThat(json.readTree(ownerProfileFolders.body()).path("data")).hasSize(3);

        // Add article1 to default (legacy endpoint), publicFolder, and privateFolder -> favorite_count stays 1
        assertThat(request(owner, "PUT", "/api/v1/collections/default/articles/" + article1, "{}").statusCode()).isEqualTo(200);
        assertThat(favoriteCount(jdbc, article1)).isEqualTo(1L);
        assertThat(request(owner, "PUT", "/api/v1/collections/" + publicFolderId + "/articles/" + article1, "{}").statusCode()).isEqualTo(200);
        assertThat(request(owner, "PUT", "/api/v1/collections/" + privateFolderId + "/articles/" + article1, "{}").statusCode()).isEqualTo(200);
        assertThat(favoriteCount(jdbc, article1)).isEqualTo(1L);

        // Add article2 only to privateFolder
        assertThat(request(owner, "PUT", "/api/v1/collections/" + privateFolderId + "/articles/" + article2, "{}").statusCode()).isEqualTo(200);
        assertThat(favoriteCount(jdbc, article2)).isEqualTo(1L);

        // GET /api/v1/collections/articles/{articleId} returns all folder IDs containing article1
        var membershipRes = request(owner, "GET", "/api/v1/collections/articles/" + article1, null);
        assertThat(membershipRes.statusCode()).as(membershipRes.body()).isEqualTo(200);
        JsonNode membershipData = json.readTree(membershipRes.body()).path("data");
        assertThat(membershipData.path("collected").asBoolean()).isTrue();
        assertThat(membershipData.path("collectionIds")).hasSize(3);

        // GET /api/v1/collections/users/{ownerId}/articles?collectionId=... enforces visibility and deduplicates
        String articlesBase = "/api/v1/collections/users/" + ownerId + "/articles";
        assertThat(totalElements(guest, articlesBase)).isEqualTo(1);
        assertThat(totalElements(guest, articlesBase + "?collectionId=" + publicFolderId)).isEqualTo(1);
        assertThat(totalElements(guest, articlesBase + "?collectionId=" + privateFolderId)).isZero();
        assertThat(totalElements(owner, articlesBase)).isEqualTo(2);
        assertThat(totalElements(owner, articlesBase + "?collectionId=" + privateFolderId)).isEqualTo(2);

        // Optional keyword & type query parameters filter collection articles and preserve backward compatibility
        long musicArticle = jdbc.queryForObject("""
                INSERT INTO content.article(author_id,article_type,status,visibility,title,body_html,content_rating,published_at)
                VALUES (?, 'MUSIC','PUBLISHED','PUBLIC','Twilight Acoustic', '', 'GENERAL',CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, ownerId);
        jdbc.update("INSERT INTO content.music_article(article_id) VALUES (?)", musicArticle);
        jdbc.update("INSERT INTO content.article_stat(article_id) VALUES (?)", musicArticle);
        long tagId = jdbc.queryForObject("""
                INSERT INTO content.tag(name, normalized_name) VALUES ('AmbientMix', 'ambientmix') RETURNING id
                """, Long.class);
        jdbc.update("INSERT INTO content.article_tag(article_id, tag_id, position) VALUES (?, ?, 0)", musicArticle, tagId);
        assertThat(request(owner, "PUT", "/api/v1/collections/" + publicFolderId + "/articles/" + musicArticle, "{}").statusCode()).isEqualTo(200);

        assertThat(totalElements(guest, articlesBase)).isEqualTo(2);
        assertThat(totalElements(guest, articlesBase + "?type=MUSIC")).isEqualTo(1);
        assertThat(totalElements(guest, articlesBase + "?type=all")).isEqualTo(2);
        assertThat(totalElements(guest, articlesBase + "?keyword=Acoustic")).isEqualTo(1);
        assertThat(totalElements(guest, articlesBase + "?keyword=ambient")).isEqualTo(1);
        assertThat(totalElements(guest, articlesBase + "?collectionId=" + publicFolderId + "&type=MUSIC&keyword=ambient")).isEqualTo(1);
        assertThat(totalElements(guest, articlesBase + "?collectionId=" + publicFolderId + "&type=VIDEO&keyword=ambient")).isZero();
        assertThat(request(guest, "GET", articlesBase + "?type=INVALID", null).statusCode()).isEqualTo(400);
        assertThat(request(owner, "DELETE", "/api/v1/collections/" + publicFolderId + "/articles/" + musicArticle, null).statusCode()).isEqualTo(200);

        // PATCH /api/v1/collections/{id} renames and toggles visibility independently
        var patchRes = request(owner, "PATCH", "/api/v1/collections/" + privateFolderId,
                "{\"name\":\"Shared Art\",\"visibility\":\"PUBLIC\"}");
        assertThat(patchRes.statusCode()).as(patchRes.body()).isEqualTo(200);
        assertThat(json.readTree(patchRes.body()).path("data").path("name").asText()).isEqualTo("Shared Art");
        assertThat(json.readTree(patchRes.body()).path("data").path("visibility").asText()).isEqualTo("PUBLIC");
        // Now guest sees both public folders and deduplicated 2 works across all folders
        assertThat(totalElements(guest, articlesBase)).isEqualTo(2);
        assertThat(totalElements(guest, articlesBase + "?collectionId=" + privateFolderId)).isEqualTo(2);

        // DELETE default folder is rejected with 400
        assertThat(request(owner, "DELETE", "/api/v1/collections/" + defaultFolderId, null).statusCode()).isEqualTo(400);

        // Remove article1 from default & publicFolder -> still in privateFolder, so favorite_count stays 1
        assertThat(request(owner, "DELETE", "/api/v1/collections/default/articles/" + article1, null).statusCode()).isEqualTo(200);
        assertThat(request(owner, "DELETE", "/api/v1/collections/" + publicFolderId + "/articles/" + article1, null).statusCode()).isEqualTo(200);
        assertThat(favoriteCount(jdbc, article1)).isEqualTo(1L);

        // Delete privateFolder -> article1 & article2 have no remaining folders, so both favorite_counts drop to 0
        assertThat(request(owner, "DELETE", "/api/v1/collections/" + privateFolderId, null).statusCode()).isEqualTo(200);
        assertThat(favoriteCount(jdbc, article1)).isZero();
        assertThat(favoriteCount(jdbc, article2)).isZero();
    }

    @Test
    void listMineCreatesDefaultFolderLazilyAndSubsequentReadsExecuteZeroWrites(@Autowired JdbcTemplate jdbc) throws Exception {
        var owner = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var reg = request(owner, "POST", "/api/v1/auth/register",
                "{\"username\":\"lazyreader\",\"email\":\"lazyreader@example.test\",\"password\":\"Password1234\"}");
        assertThat(reg.statusCode()).as(reg.body()).isEqualTo(201);
        long ownerId = json.readTree(reg.body()).path("data").path("id").asLong();
        assertThat(request(owner, "POST", "/api/v1/auth/login",
                "{\"account\":\"lazyreader\",\"password\":\"Password1234\"}").statusCode()).isEqualTo(200);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM collection.user_collection WHERE owner_id = ?", Integer.class, ownerId)).isZero();

        var firstResponse = request(owner, "GET", "/api/v1/collections", null);
        assertThat(firstResponse.statusCode()).as(firstResponse.body()).isEqualTo(200);
        JsonNode firstFolders = json.readTree(firstResponse.body()).path("data");
        assertThat(firstFolders).hasSize(1);
        long defaultFolderId = firstFolders.get(0).path("id").asLong();
        assertThat(firstFolders.get(0).path("isDefault").asBoolean()).isTrue();

        String tupleBefore = jdbc.queryForObject(
                "SELECT ctid::text || ':' || xmin::text || ':' || version FROM collection.user_collection WHERE id = ?",
                String.class, defaultFolderId);

        for (int i = 0; i < 3; i++) {
            var repeatResponse = request(owner, "GET", "/api/v1/collections", null);
            assertThat(repeatResponse.statusCode()).as(repeatResponse.body()).isEqualTo(200);
            JsonNode repeatFolders = json.readTree(repeatResponse.body()).path("data");
            assertThat(repeatFolders).hasSize(1);
            assertThat(repeatFolders.get(0).path("id").asLong()).isEqualTo(defaultFolderId);
        }

        String tupleAfter = jdbc.queryForObject(
                "SELECT ctid::text || ':' || xmin::text || ':' || version FROM collection.user_collection WHERE id = ?",
                String.class, defaultFolderId);
        assertThat(tupleAfter).isEqualTo(tupleBefore);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM collection.user_collection WHERE owner_id = ?", Integer.class, ownerId)).isEqualTo(1);
    }

    @Test
    void concurrentFirstTimeListMineRequestsSucceedWithoutConflicts(@Autowired JdbcTemplate jdbc) throws Exception {
        var owner = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var reg = request(owner, "POST", "/api/v1/auth/register",
                "{\"username\":\"concurrentreader\",\"email\":\"concurrentreader@example.test\",\"password\":\"Password1234\"}");
        assertThat(reg.statusCode()).as(reg.body()).isEqualTo(201);
        long ownerId = json.readTree(reg.body()).path("data").path("id").asLong();
        assertThat(request(owner, "POST", "/api/v1/auth/login",
                "{\"account\":\"concurrentreader\",\"password\":\"Password1234\"}").statusCode()).isEqualTo(200);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM collection.user_collection WHERE owner_id = ?", Integer.class, ownerId)).isZero();

        int concurrency = 8;
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(concurrency);
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < concurrency; i++) {
                Callable<HttpResponse<String>> task = () -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return request(owner, "GET", "/api/v1/collections", null);
                };
                futures.add(executor.submit(task));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            Long expectedDefaultId = null;
            for (Future<HttpResponse<String>> future : futures) {
                HttpResponse<String> response = future.get(20, TimeUnit.SECONDS);
                assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
                JsonNode folders = json.readTree(response.body()).path("data");
                assertThat(folders).hasSize(1);
                assertThat(folders.get(0).path("isDefault").asBoolean()).isTrue();
                long id = folders.get(0).path("id").asLong();
                if (expectedDefaultId == null) {
                    expectedDefaultId = id;
                } else {
                    assertThat(id).isEqualTo(expectedDefaultId);
                }
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM collection.user_collection WHERE owner_id = ? AND is_default",
                Integer.class, ownerId)).isEqualTo(1);
    }

    private long createPublishedArticle(JdbcTemplate jdbc, long authorId, String title) {
        long articleId = jdbc.queryForObject("""
                INSERT INTO content.article(author_id,article_type,status,visibility,title,body_html,content_rating,published_at)
                VALUES (?, 'LITERATURE','PUBLISHED','PUBLIC',?, '', 'GENERAL',CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, authorId, title);
        jdbc.update("INSERT INTO content.literature_article(article_id) VALUES (?)", articleId);
        jdbc.update("INSERT INTO content.article_stat(article_id) VALUES (?)", articleId);
        return articleId;
    }

    private long favoriteCount(JdbcTemplate jdbc, long articleId) {
        Long count = jdbc.queryForObject("SELECT favorite_count FROM content.article_stat WHERE article_id = ?", Long.class, articleId);
        return count == null ? 0L : count;
    }

    private int totalElements(HttpClient client, String path) throws Exception {
        var response = request(client, "GET", path, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data").path("totalElements").asInt();
    }

    private HttpResponse<String> request(HttpClient client, String method, String path, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("X-EUFrame-CSRF", "1")
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
