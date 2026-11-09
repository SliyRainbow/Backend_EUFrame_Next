-- Personal order lists merge shop and pass purchases by creation time before pagination.
CREATE INDEX idx_shop_order_buyer_created ON commerce.shop_order(buyer_user_id,created_at DESC,id DESC);
