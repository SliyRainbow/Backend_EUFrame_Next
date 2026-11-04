package com.eypasoft.euframe.commerce.evaluation.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Instant;
import java.util.Objects;

/**
 * 商品评价：买家对一次购买（一条订单行）的打分、文字与晒图。
 *
 * <p><strong>提交后买家不能改、商户不能删</strong>。能被卖家改写或删除的评价没有参考价值——
 * 这是评价体系存在的前提，不是实现上的偷懒。之后能发生的只有两件事：
 * 商户回复一次（{@link #reply}），平台因违规屏蔽 / 解除屏蔽（{@link #hide} / {@link #unhide}）。
 * 屏蔽只是不再公开展示，原文与处置痕迹都保留。</p>
 *
 * <p>「这条订单行是不是这个买家的、订单完成了没有、评过没有」由应用层对着订单核验，
 * 核验通过才会调到 {@link #submit}。聚合本身只守它自己能看见的不变量：
 * 星数、文字长度、晒图形态、回复与屏蔽的状态迁移。</p>
 *
 * <p>{@code orderLineId} 为 null 只表示「从旧站导入」——旧站订单没有迁移，无行可挂。</p>
 *
 * <p>{@linkplain #systemDefault() 系统默认好评}是买家逾期未评时由系统记下的一条：没有文字、恒为 5 星、
 * 没有"匿名"之说（这些由构造时的不变量保证），商户也不能回复它。它不是买家的意见，
 * 展示层据此不露作者、不当作买家的话来呈现。</p>
 */
public final class ProductEvaluation {

    public static final long UNSAVED_ID = 0L;
    public static final int CONTENT_MAX_LENGTH = 500;
    public static final int REPLY_MAX_LENGTH = 500;
    public static final int HIDE_REASON_MAX_LENGTH = 200;
    /** 系统默认好评的星数："默认好评"的定义就是好评。 */
    public static final int SYSTEM_DEFAULT_SCORE = 5;

    private final long id;
    private final long productId;
    private final Long orderLineId;
    private final long authorUserId;
    private final int score;
    private final String content;
    private final EvaluationImages images;
    private final boolean anonymous;
    private final boolean systemDefault;
    private final Instant createdAt;

    private Reply reply;
    private Hiding hiding;

    private ProductEvaluation(long id, long productId, Long orderLineId, long authorUserId, int score,
                              String content, EvaluationImages images, boolean anonymous, boolean systemDefault,
                              Instant createdAt, Reply reply, Hiding hiding) {
        EvaluationSentiment.of(score); // 顺带校验 1–5 星
        this.id = id;
        this.productId = productId;
        this.orderLineId = orderLineId;
        this.authorUserId = authorUserId;
        this.score = score;
        this.content = normalizeContent(content);
        this.images = images == null ? EvaluationImages.none() : images;
        this.anonymous = anonymous;
        this.systemDefault = systemDefault;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.reply = reply;
        this.hiding = hiding;
        if (systemDefault && (score != SYSTEM_DEFAULT_SCORE || this.content != null
                || !this.images.urls().isEmpty() || anonymous)) {
            // 与 V61 的 CHECK 同一条规则：默认好评不是买家写的，就不该带着买家才会有的东西
            throw new IllegalArgumentException("a system default evaluation carries no text, photos or anonymity");
        }
    }

    /**
     * 买家为一次已完成的购买写评价。
     *
     * <p>文字可以不写（只打星是常态），写了就按长度校验；晒图同样可空。</p>
     */
    public static ProductEvaluation submit(long productId, long orderLineId, long authorUserId, int score,
                                           String content, EvaluationImages images, boolean anonymous,
                                           Instant now) {
        if (productId <= 0) throw new IllegalArgumentException("productId must be positive");
        if (orderLineId <= 0) throw new IllegalArgumentException("orderLineId must be positive");
        if (authorUserId <= 0) throw new IllegalArgumentException("authorUserId must be positive");
        return new ProductEvaluation(UNSAVED_ID, productId, orderLineId, authorUserId, score,
                content, images, anonymous, false, now, null, null);
    }

    /**
     * 从存储重建。适配器专用：只还原既有事实，包括旧站导入的无订单行评价与系统默认好评。
     */
    public static ProductEvaluation rehydrate(long id, long productId, Long orderLineId, long authorUserId,
                                              int score, String content, EvaluationImages images,
                                              boolean anonymous, boolean systemDefault, Instant createdAt,
                                              Reply reply, Hiding hiding) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated evaluation needs a persisted id");
        return new ProductEvaluation(id, productId, orderLineId, authorUserId, score,
                content, images, anonymous, systemDefault, createdAt, reply, hiding);
    }

    /**
     * 商户回复。一条评价只回复一次，写下即定稿——买家看过之后再改写回复，
     * 等于事后修改一场已经发生的对话。
     */
    public void reply(String text, Instant now) {
        if (systemDefault) {
            // 买家什么也没说，回复无从谈起；放行的话它们还会永远挂在商户的「待回复」里
            throw new BusinessException(409, "commerce.evaluation.system_default_not_repliable",
                    "系统默认好评不能回复");
        }
        if (reply != null) {
            throw new BusinessException(409, "commerce.evaluation.already_replied", "这条评价已经回复过了");
        }
        this.reply = new Reply(requireText(text, REPLY_MAX_LENGTH,
                "commerce.evaluation.reply_required", "回复内容不能为空",
                "commerce.evaluation.reply_too_long", "回复内容过长"), Objects.requireNonNull(now, "now"));
    }

    /**
     * 平台屏蔽。理由必填：被屏蔽的买家会来问为什么，平台自己复核时也要知道当初的依据。
     */
    public void hide(long adminUserId, String reason, Instant now) {
        if (adminUserId <= 0) throw new IllegalArgumentException("adminUserId must be positive");
        if (hiding != null) {
            throw new BusinessException(409, "commerce.evaluation.already_hidden", "这条评价已经被屏蔽");
        }
        this.hiding = new Hiding(adminUserId, requireText(reason, HIDE_REASON_MAX_LENGTH,
                "commerce.evaluation.hide_reason_required", "屏蔽评价必须填写理由",
                "commerce.evaluation.hide_reason_too_long", "屏蔽理由过长"), Objects.requireNonNull(now, "now"));
    }

    /** 解除屏蔽：误判时恢复公开。处置痕迹随之清空——评价回到从未被处置的状态。 */
    public void unhide() {
        if (hiding == null) {
            throw new BusinessException(409, "commerce.evaluation.not_hidden", "这条评价没有被屏蔽");
        }
        this.hiding = null;
    }

    /** 是否公开展示。被屏蔽的评价不进店面列表，也不计入汇总。 */
    public boolean isVisible() {
        return hiding == null;
    }

    /** 是否从旧站导入（没有可挂的订单行）。 */
    public boolean isImported() {
        return orderLineId == null;
    }

    public EvaluationSentiment sentiment() {
        return EvaluationSentiment.of(score);
    }

    private static String normalizeContent(String raw) {
        if (raw == null) return null;
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > CONTENT_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.evaluation.content_too_long", "评价内容过长");
        }
        return trimmed;
    }

    private static String requireText(String raw, int maxLength, String emptyKey, String emptyMessage,
                                      String tooLongKey, String tooLongMessage) {
        String trimmed = raw == null ? "" : raw.strip();
        if (trimmed.isEmpty()) throw new BusinessException(400, emptyKey, emptyMessage);
        if (trimmed.length() > maxLength) throw new BusinessException(400, tooLongKey, tooLongMessage);
        return trimmed;
    }

    public long id() {
        return id;
    }

    public long productId() {
        return productId;
    }

    /** 对应的订单行；旧站导入的评价为 null。 */
    public Long orderLineId() {
        return orderLineId;
    }

    public long authorUserId() {
        return authorUserId;
    }

    public int score() {
        return score;
    }

    /** 评价文字；只打星未写字时为 null。 */
    public String content() {
        return content;
    }

    public EvaluationImages images() {
        return images;
    }

    public boolean anonymous() {
        return anonymous;
    }

    /** 是否系统默认好评（买家逾期未评，由系统记下）。 */
    public boolean systemDefault() {
        return systemDefault;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** 商户回复；尚未回复时为 null。 */
    public Reply reply() {
        return reply;
    }

    /** 屏蔽记录；未被屏蔽时为 null。 */
    public Hiding hiding() {
        return hiding;
    }

    /** 商户的一次回复。 */
    public record Reply(String content, Instant repliedAt) {
        public Reply {
            Objects.requireNonNull(content, "content");
            Objects.requireNonNull(repliedAt, "repliedAt");
        }
    }

    /**
     * 平台屏蔽记录。
     *
     * @param hiddenBy 处置人；其账号被删除后为 null（屏蔽本身仍然有效，见 V60 的 SET NULL）
     */
    public record Hiding(Long hiddenBy, String reason, Instant hiddenAt) {
        public Hiding {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(hiddenAt, "hiddenAt");
        }
    }
}
