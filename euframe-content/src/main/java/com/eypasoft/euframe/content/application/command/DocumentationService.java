package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.port.in.ManageDocumentationUseCase;
import com.eypasoft.euframe.content.application.port.in.ReadDocumentationUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import com.eypasoft.euframe.content.application.port.out.DocumentationStore;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.query.DocumentationView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** Official documentation is published by staff and never participates in article feeds. */
@Service
@Transactional(readOnly = true)
public class DocumentationService implements ReadDocumentationUseCase, ManageDocumentationUseCase {
    private final DocumentationStore store;
    private final RichTextSanitizerPort sanitizer;
    private final ContentBodyPolicyPort bodyPolicy;

    public DocumentationService(DocumentationStore store, RichTextSanitizerPort sanitizer, ContentBodyPolicyPort bodyPolicy) {
        this.store = store;
        this.sanitizer = sanitizer;
        this.bodyPolicy = bodyPolicy;
    }

    @Override
    public List<DocumentationView.Category> categories() { return store.categories(); }

    @Override
    public PageResult<DocumentationView.Summary> published(String keyword, Long categoryId, int page, int size) {
        return store.list(true, keyword(keyword), categoryId, window(page, size));
    }

    @Override
    public PageResult<DocumentationView.Summary> list(String keyword, Long categoryId, int page, int size) {
        return store.list(false, keyword(keyword), categoryId, window(page, size));
    }

    @Override
    public DocumentationView.Detail read(String slug) {
        return store.published(slug).orElseThrow(() -> new BusinessException(404, "文档不存在或尚未发布"));
    }

    @Override
    public DocumentationView.Detail edit(long id) {
        return store.find(id).orElseThrow(() -> new BusinessException(404, "文档不存在"));
    }

    @Override
    public Optional<String> resolveRoute(String path) {
        if (path == null || path.length() > 512 || !path.startsWith("/") || path.startsWith("//")
                || path.contains("?") || path.contains("#") || path.contains("\\")) return Optional.empty();
        return store.resolveRoute(path);
    }

    @Override
    @Transactional
    public DocumentationView.Detail save(Long id, DocumentationView.Write write, long operatorId) {
        if (operatorId <= 0) throw new BusinessException(401, "请先登录");
        if (write.categoryId() <= 0 || write.status() == null || write.position() < 0 || write.version() < 0) {
            throw new BusinessException(400, "文档参数无效");
        }
        String title = text(write.title(), 200, true);
        String slug = slug(write.slug(), 120);
        String summary = text(write.summary(), 500, false);
        String raw = text(write.bodyHtml(), 500_000, false);
        var body = sanitizer.sanitizeBody(raw);
        if (body.images().count() > 100) throw new BusinessException(400, "单篇文档最多包含100张图片");
        if (!bodyPolicy.restrictions(body.html()).isEmpty()) throw new BusinessException(400, "官方文档不支持隐藏查看条件");
        if (write.status() == DocumentationView.Status.PUBLISHED && body.plainText().isBlank() && body.images().count() == 0) {
            throw new BusinessException(400, "请填写文档正文后发布");
        }
        var sanitized = new DocumentationView.Write(write.categoryId(), slug, title, summary, body.html(),
                write.status(), write.position(), write.version());
        long savedId = store.save(id, sanitized, title + "\n" + summary + "\n" + body.plainText(), body.images().siteAssetIds(), operatorId);
        return edit(savedId);
    }

    @Override
    @Transactional
    public void delete(long id, long version) { store.delete(id, version); }

    @Override
    @Transactional
    public DocumentationView.Category saveCategory(Long id, DocumentationView.CategoryWrite write) {
        if (write.position() < 0 || write.version() < 0) throw new BusinessException(400, "分类参数无效");
        return store.saveCategory(id, new DocumentationView.CategoryWrite(slug(write.slug(), 80),
                text(write.title(), 100, true), text(write.description(), 300, false), write.position(), write.version()));
    }

    @Override
    @Transactional
    public void deleteCategory(long id, long version) { store.deleteCategory(id, version); }

    private static PageWindow window(int page, int size) { return new PageWindow(Math.max(0, page - 1), Math.max(1, Math.min(size, 100))); }
    private static String keyword(String value) { return text(value, 100, false); }
    private static String slug(String value, int max) {
        String normalized = text(value, max, true);
        if (!normalized.matches("[a-z0-9]+(-[a-z0-9]+)*")) throw new BusinessException(400, "地址标识仅支持小写字母、数字和连字符");
        return normalized;
    }
    private static String text(String value, int max, boolean required) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.length() > max || (required && normalized.isEmpty())) throw new BusinessException(400, "字段为空或超过长度限制");
        return normalized;
    }
}
