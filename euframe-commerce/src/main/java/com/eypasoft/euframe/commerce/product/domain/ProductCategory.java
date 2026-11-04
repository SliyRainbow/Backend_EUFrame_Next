package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.regex.Pattern;

/**
 * 商品分类。
 *
 * <p>后台分类管理落地后，它从纯读 record 长成了聚合：「停用还有启用中子分类的分类」
 * 「删除还有子分类的分类」这类不变量出现了，需要有一个地方集中看守——
 * 散落在编排层就等于每个调用方都要自觉检查。</p>
 *
 * <p>层级由 {@code parentId} 表达，且只到两级（父分类必须是顶层，这条跨行规则在应用层）。
 * 「自己是自己的父亲」由 {@link #moveTo} 与数据库 CHECK 双保险；
 * 更长的环不会出现——两级层级下，环只可能是自环。</p>
 *
 * <p>与数据库约束是双保险：这里给出可翻译的业务错误，{@code ck_product_category_slug}
 * 等约束兜住绕过领域层的写入路径。</p>
 */
public final class ProductCategory {

    /** 未落库的新分类用它占位，避免用 0 或 -1 这种需要读注释才知道含义的魔数。 */
    public static final long UNSAVED_ID = 0L;

    /** 与 {@code ck_product_category_slug} 一致：小写字母数字与连字符，不得以连字符开头。 */
    public static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    /** 与 {@code display_name} 列宽一致。slug 列同宽，也用它兜底。 */
    public static final int NAME_MAX_LENGTH = 60;

    /** 与 {@code description} 列宽一致。 */
    public static final int DESCRIPTION_MAX_LENGTH = 300;

    private final long id;
    private Long parentId;
    private String slug;
    private String displayName;
    private String description;
    private int position;
    private boolean active;

    private ProductCategory(long id, Long parentId, String slug, String displayName,
                            String description, int position, boolean active) {
        this.id = id;
        this.parentId = requireParentId(parentId);
        this.slug = requireSlug(slug);
        this.displayName = requireDisplayName(displayName);
        this.description = optionalDescription(description);
        this.position = requirePosition(position);
        this.active = active;
    }

    /** 后台新建分类。新建必然启用——「先建一个停用的分类」没有业务场景。 */
    public static ProductCategory create(String slug, String displayName, String description,
                                         Long parentId, int position) {
        return new ProductCategory(UNSAVED_ID, parentId, slug, displayName, description, position, true);
    }

    /** 从存储重建。适配器专用：不校验状态迁移，只还原既有事实。 */
    public static ProductCategory rehydrate(long id, Long parentId, String slug, String displayName,
                                            String description, int position, boolean active) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated category needs a persisted id");
        return new ProductCategory(id, parentId, slug, displayName, description, position, active);
    }

    /** 修改描述性字段与排序。slug 的全站查重在应用层——那是跨行规则，单行聚合回答不了。 */
    public void update(String slug, String displayName, String description, int position) {
        this.slug = requireSlug(slug);
        this.displayName = requireDisplayName(displayName);
        this.description = optionalDescription(description);
        this.position = requirePosition(position);
    }

    /**
     * 换挂载点。{@code null} 表示提回顶层。
     *
     * <p>这里只挡「自己是自己的父亲」；「父分类必须存在、是顶层、启用中」要看别的行，
     * 由应用层在调用前校验。</p>
     */
    public void moveTo(Long parentId) {
        if (parentId != null && parentId == id) {
            throw new BusinessException(400, "commerce.category.invalid_parent",
                    "父分类不存在或不可作为父分类");
        }
        this.parentId = requireParentId(parentId);
    }

    public void activate() {
        this.active = true;
    }

    public void deactivate() {
        this.active = false;
    }

    /** 是否为顶层分类。店面把顶层分类摆成一排筛选，子分类收在其下。 */
    public boolean isRoot() {
        return parentId == null;
    }

    private static String requireSlug(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (!SLUG_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(400, "commerce.category.slug_invalid", "分类标识格式不合法");
        }
        if (trimmed.length() > NAME_MAX_LENGTH) {
            // 在这里报可读的业务错误，而不是让超长值一路走到数据库抛截断异常
            throw new BusinessException(400, "commerce.category.slug_too_long", "分类标识过长");
        }
        return trimmed;
    }

    private static String requireDisplayName(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, "commerce.category.name_required", "分类名称不能为空");
        }
        if (trimmed.length() > NAME_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.category.name_too_long", "分类名称过长");
        }
        return trimmed;
    }

    private static String optionalDescription(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > DESCRIPTION_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.category.description_too_long", "分类描述过长");
        }
        return trimmed;
    }

    private static int requirePosition(int position) {
        if (position < 0) throw new IllegalArgumentException("position must not be negative");
        return position;
    }

    private static Long requireParentId(Long parentId) {
        if (parentId != null && parentId <= 0) {
            throw new IllegalArgumentException("parentId must be positive when present");
        }
        return parentId;
    }

    public long id() {
        return id;
    }

    public Long parentId() {
        return parentId;
    }

    public String slug() {
        return slug;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public int position() {
        return position;
    }

    public boolean active() {
        return active;
    }
}
