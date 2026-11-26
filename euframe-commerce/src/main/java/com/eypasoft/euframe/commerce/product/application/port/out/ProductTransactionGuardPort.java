package com.eypasoft.euframe.commerce.product.application.port.out;

/**
 * 查询商品是否存在尚未办结的订单或售后单，供商品删除前置校验使用。
 */
public interface ProductTransactionGuardPort {

    /**
     * 判断指定商品是否关联待付款、待发货、已发货订单，或尚未终结的售后单。
     *
     * @param productId 商品标识
     * @return 存在未完结交易或售后时返回 {@code true}
     */
    boolean hasUnclosedTransactions(long productId);
}
