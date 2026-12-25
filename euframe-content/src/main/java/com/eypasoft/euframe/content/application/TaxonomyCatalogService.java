package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 作品分类目录应用服务：在五大固定内容主分区（{@link ArticleType}）下维护最多两级子分类树及启停/删除生命周期不变量。
 */
@Service
public class TaxonomyCatalogService implements GetContentTaxonomyUseCase, ManageContentTaxonomyUseCase {
    private static final String KEY_PATTERN = "^[a-z0-9]+([_-][a-z0-9]+)*$";
    private static final String ICON_PATTERN = "^i-[a-z0-9-]+$";

    private final TaxonomyCatalogPort catalog;

    public TaxonomyCatalogService(TaxonomyCatalogPort catalog) {
        this.catalog = catalog;
    }

    @Override
    @Transactional(readOnly = true)
    public ContentTaxonomyView.Catalog getCatalog(ArticleType articleType, boolean activeOnly) {
        return catalog.findCatalog(articleType, activeOnly);
    }

    @Override
    @Transactional
    public ContentTaxonomyView.Term createTerm(ArticleType articleType, TermCommand command) {
        if (articleType == null) throw new BusinessException(400, "必须指定所属主分区");
        TermCommand cleaned = normalized(command);
        validateParentConstraint(null, articleType, cleaned.parentId(), cleaned.active());
        return catalog.insertTerm(articleType, cleaned);
    }

    @Override
    @Transactional
    public ContentTaxonomyView.Term updateTerm(long termId, TermCommand command) {
        if (termId <= 0) throw new BusinessException(400, "分类 ID 无效");
        ContentTaxonomyView.Term existing = catalog.findTerm(termId)
                .orElseThrow(() -> new BusinessException(404, "分类不存在"));
        TermCommand cleaned = normalized(command);
        validateParentConstraint(termId, existing.articleType(), cleaned.parentId(), cleaned.active());
        if (cleaned.parentId() != null && catalog.hasAnyChildren(termId)) {
            throw new BusinessException(409, "该分类下已包含细分类，不能再降为其他分类的子项");
        }
        if (!cleaned.active() && existing.active() && catalog.hasActiveChildren(termId)) {
            throw new BusinessException(409, "请先停用该分类下的启用子项，再停用父级分类");
        }
        return catalog.updateTerm(termId, cleaned);
    }

    @Override
    @Transactional
    public void deleteTerm(long termId) {
        if (termId <= 0) throw new BusinessException(400, "分类 ID 无效");
        if (catalog.findTerm(termId).isEmpty()) {
            throw new BusinessException(404, "分类不存在");
        }
        if (catalog.hasAnyChildren(termId)) {
            throw new BusinessException(409, "请先删除或移走该分类下的细分类");
        }
        if (catalog.isReferencedByArticles(termId)) {
            throw new BusinessException(409, "该分类已被存量作品引用，为保护归档记录不可删除，请改为停用");
        }
        catalog.deleteTerm(termId);
    }

    private void validateParentConstraint(Long selfId, ArticleType articleType, Long parentId, boolean active) {
        if (parentId == null) return;
        if (selfId != null && selfId.equals(parentId)) {
            throw new BusinessException(400, "分类不能将自身设为上级分类");
        }
        ContentTaxonomyView.Term parent = catalog.findTerm(parentId)
                .orElseThrow(() -> new BusinessException(404, "指定的上级分类不存在"));
        if (parent.articleType() != articleType) {
            throw new BusinessException(409, "上级分类必须与当前分类归属同一主分区");
        }
        if (parent.parentId() != null) {
            throw new BusinessException(409, "主分区下最多支持两级子分类");
        }
        if (active && !parent.active()) {
            throw new BusinessException(409, "上级分类已停用，不能启用或新增其下属子分类");
        }
    }

    private static TermCommand normalized(TermCommand command) {
        if (command == null) throw new BusinessException(400, "分类参数不能为空");
        String key = required(command.key(), "分类标识");
        if (!key.matches(KEY_PATTERN)) {
            throw new BusinessException(400, "分类标识仅支持小写字母、数字及连字符或下划线");
        }
        String icon = optional(command.icon());
        if (icon != null && (icon.length() > 128 || !icon.matches(ICON_PATTERN))) {
            throw new BusinessException(400, "分类图标标识格式无效");
        }
        return new TermCommand(
                key,
                required(command.nameZh(), "分类中文名"),
                required(command.nameEn(), "分类英文名"),
                optional(command.description()),
                icon,
                command.parentId(),
                command.active(),
                position(command.position())
        );
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) throw new BusinessException(400, field + "不能为空");
        return value.trim();
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static int position(int value) {
        if (value < 0) throw new BusinessException(400, "排序值不能小于 0");
        return value;
    }
}
