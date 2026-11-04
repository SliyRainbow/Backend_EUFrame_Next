-- V58: 商品收藏（心愿单）。
--
-- 站内此前有两种收藏：论坛帖子（forum.topic_favorite）与作品（collection.*）。
-- 商品是第三种，但它不共用前两者的表——collection 是「收藏夹 + 条目」的两级模型
-- （用户可以建多个夹子），而商品收藏当前只需要「收没收藏」这一位。
-- 硬塞进 collection 会逼它的每个查询都先回答「这条是作品还是商品」。
--
-- 与 forum.topic_favorite 同构：业务复合主键，没有代理键——
-- 「同一个人对同一件商品只能收藏一次」本身就是主键要表达的事，
-- 加代理键反而要另配唯一约束来维持同一条规则。

CREATE TABLE commerce.product_favorite (
    user_id bigint NOT NULL,
    product_id bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, product_id),
    -- 账号注销时收藏跟着走：它只对这个买家有意义。
    CONSTRAINT fk_product_favorite_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account (id) ON DELETE CASCADE,
    -- 商品被删时收藏条目跟着消失：买家不该在心愿单里留着一个已不存在的商品。
    CONSTRAINT fk_product_favorite_product FOREIGN KEY (product_id)
        REFERENCES commerce.product (id) ON DELETE CASCADE
);
-- 「我的收藏」列表与计数：本人的、新收藏的在前。
-- 主键 (user_id, product_id) 已能覆盖按用户查，但排序要走 created_at，
-- 单独一条索引免得每次都回表排序。
CREATE INDEX idx_product_favorite_user
    ON commerce.product_favorite (user_id, created_at DESC);
-- 纯为 fk_product_favorite_product 兜底（V3 立的规矩：每个外键都要有以其列打头的索引）。
-- 同时服务于商品详情页的「多少人收藏了这件商品」。
CREATE INDEX idx_product_favorite_product
    ON commerce.product_favorite (product_id, created_at DESC);

COMMENT ON TABLE commerce.product_favorite IS
    'Buyer wishlist. One row per (user, product); deleting either side removes it.';
