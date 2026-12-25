package com.eypasoft.euframe.commerce.order.application.port.out;

import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;

import java.util.List;
import java.util.Optional;

/**
 * 收货地址簿的持久化出站端口。
 *
 * <p>地址簿没有分页：一个人的收货地址是十几条量级，分页只会让前端多一次往返。</p>
 */
public interface ShippingAddressPersistencePort {

    /** 新建或更新。返回带已落库 id 的地址。 */
    ShippingAddress save(ShippingAddress address);

    /** 按 id 取。归属校验由应用层做——端口不替调用方判断谁能看谁的地址。 */
    Optional<ShippingAddress> findById(long addressId);

    /** 某人的全部地址：默认地址在前，其余新的在前。 */
    List<ShippingAddress> findByUser(long userId);

    /** 某人的默认地址，用于结算页预选。 */
    Optional<ShippingAddress> findDefaultOf(long userId);

    /** 删除。返回是否真的删掉了一行——删别人的地址会是 false，应用层据此回 404。 */
    boolean deleteByIdAndUser(long addressId, long userId);

    /**
     * 把某人除 {@code keepId} 外的地址全部取消默认。
     *
     * <p>设默认是「先清旧的、再设新的」两步，清这一步必须是一条 UPDATE：
     * 逐条读出来改写在并发下会互相覆盖，也撑不住地址多的账号。</p>
     */
    void clearDefaultExcept(long userId, long keepId);
}
