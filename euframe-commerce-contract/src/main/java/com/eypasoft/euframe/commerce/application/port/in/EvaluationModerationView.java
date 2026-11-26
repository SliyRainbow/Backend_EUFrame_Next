package com.eypasoft.euframe.commerce.application.port.in;

import java.time.Instant;
import java.util.List;

/**
 * 平台处置台看到的一条评价。
 *
 * <p>与公开视图不同，这里<strong>总是带出作者</strong>：匿名是对公众匿名，
 * 违规内容平台要追得到人。{@code anonymous} 仍然下发，处置人要知道这条在前台是匿名的；
 * {@code systemDefault} 同理——默认好评在前台不露作者。</p>
 *
 * @param orderLineId     对应的订单行；从旧站导入的评价为 null
 * @param authorName      作者展示名；账号已不存在时为 null
 * @param skuName         所购规格；旧站导入的评价为 null
 * @param productTitle    商品标题；商品已删除时评价随之级联删除，所以正常不会为 null
 * @param productCoverUrl 商品主图地址；未设置时为 null
 * @param hiddenBy        处置人 ID；未屏蔽，或处置人账号已删除时为 null
 * @param hiddenByName    处置人展示名；未屏蔽或处置人账号已不存在时为 null
 */
public record EvaluationModerationView(
        long id,
        long productId,
        String productTitle,
        String productCoverUrl,
        Long orderLineId,
        long authorUserId,
        String authorName,
        String authorAvatar,
        boolean anonymous,
        boolean systemDefault,
        int score,
        String content,
        List<String> imageUrls,
        String skuName,
        Instant createdAt,
        String replyContent,
        Instant repliedAt,
        Long hiddenBy,
        String hiddenByName,
        String hiddenReason,
        Instant hiddenAt
) {
    public EvaluationModerationView {
        imageUrls = List.copyOf(imageUrls == null ? List.of() : imageUrls);
    }

    public EvaluationModerationView(
            long id,
            long productId,
            String productTitle,
            Long orderLineId,
            long authorUserId,
            String authorName,
            String authorAvatar,
            boolean anonymous,
            boolean systemDefault,
            int score,
            String content,
            List<String> imageUrls,
            String skuName,
            Instant createdAt,
            String replyContent,
            Instant repliedAt,
            Long hiddenBy,
            String hiddenReason,
            Instant hiddenAt
    ) {
        this(
                id, productId, productTitle, null, orderLineId, authorUserId, authorName, authorAvatar,
                anonymous, systemDefault, score, content, imageUrls, skuName, createdAt, replyContent,
                repliedAt, hiddenBy, null, hiddenReason, hiddenAt
        );
    }

    public boolean hidden() {
        return hiddenAt != null;
    }
}
