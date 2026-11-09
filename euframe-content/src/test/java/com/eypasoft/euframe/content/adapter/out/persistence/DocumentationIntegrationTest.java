package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupRichTextSanitizer;
import com.eypasoft.euframe.content.application.command.DocumentationService;
import com.eypasoft.euframe.content.application.query.DocumentationView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentationIntegrationTest {
    private static final long AUTHOR = 9_915_001;
    private static final long ASSET = 9_915_002;
    private static final long OTHER = 9_915_003;
    private JdbcTemplate jdbc;
    private NamedParameterJdbcTemplate named;
    private TransactionTemplate transaction;
    private DocumentationService service;
    private long categoryId;

    @BeforeEach
    void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        named = new NamedParameterJdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        service = new DocumentationService(new JdbcDocumentationStore(named), new JsoupRichTextSanitizer(), new JsoupContentBodyPolicy());
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                VALUES (?, 'documentation-editor','x','EDITOR',1,now(),now()), (?, 'documentation-other','x','USER',1,now(),now())
                """, AUTHOR, OTHER);
        jdbc.update("""
                INSERT INTO content.media_asset(id,owner_id,storage_location_code,storage_key,original_filename,
                    media_kind,mime_type,byte_size,status)
                VALUES (?,?,'s3','documentation/image','image.png','IMAGE','image/png',100,'READY')
                """, ASSET, AUTHOR);
        var category = transaction.execute(status -> service.saveCategory(null,
                new DocumentationView.CategoryWrite("integration-documents", "Test documents", "", 10, 0)));
        categoryId = Long.parseLong(category.id());
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.document WHERE created_by IN (?,?)", AUTHOR, OTHER);
        jdbc.update("DELETE FROM content.document_category WHERE slug='integration-documents'");
        jdbc.update("DELETE FROM content.media_asset WHERE id=?", ASSET);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?)", AUTHOR, OTHER);
    }

    private DocumentationView.Write write(String slug, String body, DocumentationView.Status status, long version) {
        return new DocumentationView.Write(categoryId, slug, "Document 100%_", "Summary", body, status, 0, version);
    }

    @Test
    void draftAndUnpublishedDocumentsNeverEnterPublicQueriesOrAliasResolution() {
        var draft = transaction.execute(s -> service.save(null, write("guide", "<p>Guide</p>", DocumentationView.Status.DRAFT, 0), AUTHOR));
        long id = Long.parseLong(draft.id());
        jdbc.update("INSERT INTO content.document_route(path,document_id) VALUES ('/literature/9915001',?)", id);
        assertThat(service.published("Guide", null, 1, 20).content()).isEmpty();
        assertThat(service.resolveRoute("/literature/9915001")).isEmpty();
        assertThatThrownBy(() -> service.read("guide")).isInstanceOf(BusinessException.class);
        var published = transaction.execute(s -> service.save(id, write("guide", "<p>Guide</p>", DocumentationView.Status.PUBLISHED, draft.version()), AUTHOR));
        assertThat(service.read("guide").id()).isEqualTo(draft.id());
        assertThat(service.published("%_", null, 1, 1).content()).hasSize(1);
        assertThat(service.resolveRoute("/literature/9915001")).contains("/docs/guide");
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> service.delete(id, published.version())))
                .isInstanceOf(BusinessException.class);
        transaction.executeWithoutResult(s -> service.save(id, write("guide", "<p>Guide</p>", DocumentationView.Status.ARCHIVED, published.version()), AUTHOR));
        assertThat(service.resolveRoute("/literature/9915001")).isEmpty();
    }

    @Test
    void concurrentEditsAndDuplicateSlugsDoNotOverwriteExistingDocuments() {
        var first = transaction.execute(s -> service.save(null, write("conflict", "<p>Original</p>", DocumentationView.Status.DRAFT, 0), AUTHOR));
        long id = Long.parseLong(first.id());
        transaction.executeWithoutResult(s -> service.save(id,
                write("conflict", "<p>New version</p>", DocumentationView.Status.DRAFT, first.version()), AUTHOR));
        assertThatThrownBy(() -> transaction.execute(s -> service.save(id,
                write("conflict", "<p>Stale</p>", DocumentationView.Status.DRAFT, first.version()), AUTHOR))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> transaction.execute(s -> service.save(null,
                write("conflict", "<p>Duplicate</p>", DocumentationView.Status.DRAFT, 0), AUTHOR))).isInstanceOf(BusinessException.class);
        assertThat(service.edit(id).bodyHtml()).isEqualTo("<p>New version</p>");
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> service.deleteCategory(categoryId, 0))).isInstanceOf(BusinessException.class);
    }

    @Test
    void imageOwnershipPublicationAndDeletionProtectionRemainConsistent() {
        String body = "<p>Guide<img src=\"/api/content/media-assets/" + ASSET + "/content\"></p>";
        assertThatThrownBy(() -> transaction.execute(s -> service.save(null,
                write("private-image", body, DocumentationView.Status.PUBLISHED, 0), OTHER))).isInstanceOf(BusinessException.class);
        assertThat(service.list("", categoryId, 1, 20).content()).isEmpty();
        var doc = transaction.execute(s -> service.save(null, write("image", body, DocumentationView.Status.DRAFT, 0), AUTHOR));
        var visibility = new JdbcMediaAssetVisibilityReader(named);
        assertThat(visibility.readableReferences(ASSET, ContentRating.GENERAL)).isEmpty();
        assertThat(named.queryForObject("SELECT " + MediaAssetUsageSql.IN_USE + " FROM content.media_asset asset WHERE id=:id",
                Map.of("id", ASSET), Boolean.class)).isTrue();
        transaction.executeWithoutResult(s -> service.save(Long.parseLong(doc.id()),
                write("image", body, DocumentationView.Status.PUBLISHED, doc.version()), OTHER));
        assertThat(visibility.readableReferences(ASSET, ContentRating.GENERAL)).hasSize(1);
    }

    @Test
    void sanitizesScriptsAndRejectsConditionalContentInOfficialDocuments() {
        var doc = transaction.execute(s -> service.save(null,
                write("safe", "<p>Safe<script>alert(1)</script></p>", DocumentationView.Status.PUBLISHED, 0), AUTHOR));
        assertThat(doc.bodyHtml()).isEqualTo("<p>Safe</p>");
        assertThatThrownBy(() -> transaction.execute(s -> service.save(null,
                write("hidden", "<div data-hide=\"pass\"><p>Hidden</p></div>", DocumentationView.Status.PUBLISHED, 0), AUTHOR)))
                .isInstanceOf(BusinessException.class);
    }
}
